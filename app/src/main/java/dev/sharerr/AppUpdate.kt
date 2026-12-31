package dev.sharerr

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

private const val apiRoot="https://api.github.com/repos/Metaphor-pump/shareRR/releases"
private const val releaseSite="https://github.com/Metaphor-pump/shareRR/releases"
private const val apkLimit=128L*1024*1024
private val versionFormat=Regex("""[0-9]{1,6}\.[0-9]{1,6}\.[0-9]{1,6}""")

internal data class AppRelease(val version:String,val notes:String,val asset:Long,val bytes:Long,val sha:String) {
    fun newer(current:String):Boolean {
        val installed=current.split('.').map(String::toInt)
        val next=version.split('.').map(String::toInt)
        return next.indices.firstOrNull { next[it]!=installed[it] }?.let { next[it]>installed[it] } ?: false
    }
}

internal fun parseRelease(json:JSONObject):AppRelease {
    require(!json.getBoolean("draft") && !json.getBoolean("prerelease"))
    val tag=json.getString("tag_name")
    val version=tag.removePrefix("v")
    require(tag=="v"+version && version.matches(versionFormat))
    val assets=json.getJSONArray("assets")
    val item=(0 until assets.length()).map { assets.getJSONObject(it) }.singleOrNull {
        it.optString("name")=="ShareRR-$version.apk" && it.optString("state")=="uploaded"
    }
    requireNotNull(item) { "缺少匹配版本的正式版 APK" }
    val sha=item.getString("digest")
    require(sha.matches(Regex("sha256:[a-f0-9]{64}")))
    return AppRelease(version,json.optString("body","").take(8000),item.getLong("id").also { require(it>0) },
        item.getLong("size").also { require(it in 1..apkLimit) },sha.substringAfter(':'))
}

private class UpdateError(val reason:String):IOException()
private suspend fun <T> releaseRequest(key:String,asset:Long?=null,read:suspend (InputStream)->T):T=withContext(Dispatchers.IO) {
    var url=URL(if(asset==null) "$apiRoot/latest" else "$apiRoot/assets/$asset")
    repeat(4) {
        ensureActive()
        val connection=url.openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects=false
            connection.useCaches=false
            connection.connectTimeout=12000
            connection.readTimeout=20000
            connection.setRequestProperty("User-Agent","ShareRR/"+BuildConfig.VERSION_NAME)
            connection.setRequestProperty("Accept",if(asset==null) "application/vnd.github+json" else "application/octet-stream")
            // Never forward the optional GitHub credential to a signed asset redirect.
            if(it==0 && key.isNotBlank()) connection.setRequestProperty("Authorization","Bearer $key")
            when(connection.responseCode) {
                200 -> return@withContext connection.inputStream.use { stream -> read(stream) }
                301,302,303,307,308 -> {
                    require(asset!=null)
                    url=URL(url,connection.getHeaderField("Location"))
                    require(url.protocol=="https" && url.userInfo==null && url.port==-1 &&
                        url.host in setOf("release-assets.githubusercontent.com","objects.githubusercontent.com","github.com"))
                }
                401,403,404 -> throw UpdateError("未能读取发布页。私有仓库可在浏览器登录 GitHub 后下载，或使用仅限此仓库的只读令牌。")
                else -> throw UpdateError("GitHub 暂时不可用，请稍后重试")
            }
        } finally { connection.disconnect() }
    }
    throw UpdateError("下载跳转次数过多")
}

private suspend fun latestRelease(key:String)=releaseRequest(key) { stream ->
    val reader=stream.bufferedReader()
    val text=StringBuilder()
    val buffer=CharArray(4096)
    while(true) {
        val n=reader.read(buffer)
        if(n<0) break
        require(text.length+n<=512*1024)
        text.append(buffer,0,n)
    }
    parseRelease(JSONObject(text.toString()))
}

@Suppress("DEPRECATION")
private fun checkInstaller(context:Context,file:File,release:AppRelease) {
    val pm=context.packageManager
    val flag=PackageManager.GET_SIGNING_CERTIFICATES
    val next=pm.getPackageArchiveInfo(file.absolutePath,flag) ?: throw UpdateError("无法解析安装包")
    val current=pm.getPackageInfo(context.packageName,flag)
    val trusted=current.signingInfo?.apkContentsSigners?.toSet().orEmpty()
    if(next.packageName!=context.packageName || next.longVersionCode<=current.longVersionCode ||
        next.versionName!=release.version || trusted.isEmpty() || next.signingInfo?.apkContentsSigners?.toSet()!=trusted ||
        (next.applicationInfo?.flags ?: 0) and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
        throw UpdateError("安装包的应用标识、版本或签名不匹配，已停止安装")
}

internal suspend fun cacheRelease(dir:File,release:AppRelease,stream:InputStream,progress:(Int)->Unit,
                                  verify:(File)->Unit):File {
    dir.mkdirs()
    val file=File.createTempFile("ShareRR-","-"+release.version+".apk",dir)
    try {
        val hash=MessageDigest.getInstance("SHA-256")
        var received=0L
        var percent=-1
        file.outputStream().use { output ->
            val buffer=ByteArray(32768)
            while(true) {
                currentCoroutineContext().ensureActive()
                val n=stream.read(buffer)
                if(n<0) break
                received+=n
                if(received>release.bytes) throw UpdateError("下载的文件过大，请重新检查更新")
                hash.update(buffer,0,n)
                output.write(buffer,0,n)
                val next=(100*received/release.bytes).toInt()
                if(next!=percent) { percent=next; progress(percent) }
            }
        }
        if(received!=release.bytes || hash.digest().joinToString("") { "%02x".format(it) }!=release.sha)
            throw UpdateError("下载文件校验失败，请重新下载")
        currentCoroutineContext().ensureActive()
        verify(file)
        dir.listFiles()?.filter { it!=file && it.lastModified()<System.currentTimeMillis()-86400000L }?.forEach { it.delete() }
        return file
    } catch(e:Exception) { file.delete();throw e }
}

private suspend fun downloadRelease(context:Context,release:AppRelease,key:String,progress:(Int)->Unit):File =
    releaseRequest(key,release.asset) { stream ->
        cacheRelease(File(context.cacheDir,"updates"),release,stream,progress) { checkInstaller(context,it,release) }
    }

@Composable internal fun UpdateRow() {
    var show by remember { mutableStateOf(false) }
    SettingRow("检查更新","ShareRR "+BuildConfig.VERSION_NAME,click={show=true})
    if(show) UpdateDialog {show=false}
}

@Composable internal fun UpdateDialog(query:suspend (String)->AppRelease=::latestRelease,close:()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var latest by remember { mutableStateOf<AppRelease?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var percent by remember { mutableIntStateOf(-1) }
    var ready by remember { mutableStateOf<File?>(null) }
    var privateAccess by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    fun request(action:suspend ()->Unit) {
        if(busy) return
        busy=true
        error=""
        scope.launch {
            try { action() }
            catch(e:CancellationException) { throw e }
            catch(e:UpdateError) { error=e.reason }
            catch(_:Exception) { error="获取更新失败，请检查网络或在浏览器中查看发布页" }
            finally { busy=false;percent=-1 }
        }
    }
    fun check()=request { latest=query(token.trim()) }
    LaunchedEffect(Unit) { check() }
    val release=latest
    val newer=release?.newer(BuildConfig.VERSION_NAME)==true
    val apk=ready
    fun open(intent:Intent) {
        try { context.startActivity(intent) }
        catch(_:Exception) { error="无法打开，请在浏览器中查看发布页" }
    }
    AlertDialog(onDismissRequest=close,properties=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn),
        title={ Text(if(newer) "发现新版本 "+release.version else "检查更新") },
        text={ Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("当前版本 "+BuildConfig.VERSION_NAME)
            if(busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(if(percent<0) "正在检查 GitHub Release…" else "正在下载并校验 $percent%")
            }
            if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
            if(release!=null && !newer) Text("当前已是最新版本")
            if(apk!=null) Text("校验通过，请在系统安装器中确认更新。")
            if(release!=null && newer && apk==null) Text(release.notes,fontSize=14.sp)
            if(release==null && !busy) {
                TextButton(onClick={ privateAccess=!privateAccess;token="" }) {
                    Text(if(privateAccess) "不使用令牌" else "私有仓库访问")
                }
                if(privateAccess) {
                    Text("可选用仅限 shareRR 且 Contents 只读的 GitHub 令牌。仅本次使用，关闭后不保存。",fontSize=13.sp)
                    OutlinedTextField(token,{token=it},singleLine=true,label={Text("只读令牌")},
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),
                        visualTransformation=PasswordVisualTransformation())
                }
            }
            TextButton(onClick={open(Intent(Intent.ACTION_VIEW,"$releaseSite/latest".toUri()))}) { Text("在浏览器查看发布页") }
        } },
        confirmButton={
            if(!busy) when {
                apk!=null -> TextButton(onClick={
                    if(!context.packageManager.canRequestPackageInstalls()) {
                        error="允许 ShareRR 安装应用后，请返回再点安装"
                        open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,("package:"+context.packageName).toUri()))
                    } else {
                        val uri=FileProvider.getUriForFile(context,context.packageName+".postimages",apk)
                        open(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }
                }) {Text("安装")}
                release==null -> TextButton(onClick={check()}) {Text("重新检查")}
                newer -> TextButton(onClick={request {
                    percent=0
                    ready=downloadRelease(context,release,token.trim()) { percent=it }
                    token=""
                }}) {Text("下载更新")}
            }
        },dismissButton={TextButton(onClick=close) {Text(if(busy) "取消" else "关闭")}})
}
