package dev.sharerr

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.*
import com.google.mlkit.nl.translate.*
import com.google.mlkit.common.model.DownloadConditions
import kotlinx.coroutines.*
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private suspend fun <T> com.google.android.gms.tasks.Task<T>.waitForResult():T=suspendCancellableCoroutine { pending ->
    addOnSuccessListener { if(pending.isActive) pending.resume(it) }
    addOnFailureListener { if(pending.isActive) pending.resumeWithException(it) }
    addOnCanceledListener {pending.cancel()}
}

private val languages=mapOf("zh" to "中文","en" to "英语","ja" to "日语","ko" to "韩语",
    "ru" to "俄语","fr" to "法语","de" to "德语","es" to "西班牙语","pt" to "葡萄牙语",
    "it" to "意大利语","th" to "泰语","ar" to "阿拉伯语","vi" to "越南语")

internal fun likelyLanguage(text:String)=when {
    text.any { it in 'ぁ'..'ヿ' } -> "ja"
    text.any { it in '가'..'힣' } -> "ko"
    text.any { it in 'А'..'я' } -> "ru"
    text.any { it in 'ก'..'๛' } -> "th"
    text.any { it in 'ء'..'ي' } -> "ar"
    text.count { it in '一'..'鿿' } > text.count { it in 'a'..'z' || it in 'A'..'Z' }/2 -> "zh"
    else -> "en"
}
@Composable private fun Language(name:String,active:Boolean,set:(String)->Unit) {
    var expanded by remember {mutableStateOf(false)}
    Box {
        TextButton(enabled=active,onClick={expanded=true}) {Text(languages.getValue(name)+" ▾")}
        DropdownMenu(expanded,{expanded=false}) {
            languages.forEach { (tag,label) ->
                DropdownMenuItem(text={Text(label)},onClick={expanded=false;set(tag)})
            }
        }
    }
}

@Composable internal fun TranslationPanel(body:String,close:()->Unit) {
    var from by remember {mutableStateOf(likelyLanguage(body))}
    var to by remember {mutableStateOf(if(from=="zh")"en" else "zh")}
    var busy by remember {mutableStateOf(false)}
    var message by remember {mutableStateOf("")}
    val scope=rememberCoroutineScope()
    AlertDialog(onDismissRequest=close,title={Text("翻译")},text={
        Column {
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Language(from,!busy) {from=it;message=""}
                Text(" → ")
                Language(to,!busy) {to=it;message=""}
            }
            SelectionContainer {
                Text(message.ifBlank { body },Modifier.fillMaxWidth().heightIn(max=260.dp).verticalScroll(rememberScrollState()),
                    fontSize=16.sp,lineHeight=24.sp)
            }
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=12.dp))
            Text("在设备上翻译。首次使用会下载所选语言的模型，建议连接无线网络。",Modifier.padding(top=14.dp),fontSize=12.sp,color=Muted)
        }
    },confirmButton={TextButton(enabled=!busy && from!=to && body.isNotBlank(),onClick={
        busy=true
        scope.launch {
            try {
                val config=TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build()
                val translator=Translation.getClient(config)
                try {
                    translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).waitForResult()
                    val paragraphs=body.split('\n').flatMap { it.chunked(1800) }
                    message=paragraphs.map {translator.translate(it).waitForResult()}.joinToString("\n")
                } finally {translator.close()}
            } catch(cancel:CancellationException) {throw cancel}
              catch(_:Exception) {message="暂时无法翻译，请检查模型下载或网络后重试。"}
              finally { busy=false }
        }
    }) {Text(if(busy)"正在准备" else "翻译")}},dismissButton={TextButton(onClick=close){Text("关闭")}})
}
