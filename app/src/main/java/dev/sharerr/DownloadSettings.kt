package dev.sharerr

import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.work.WorkInfo
import androidx.work.WorkManager

@Composable private fun folderPicker(store:PreferenceStore,kind:SaveKind,selected:(SaveTarget)->Unit):()->Unit {
    val context=LocalContext.current
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if(uri!=null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                store.change(store.config.with(kind.pathKey,uri.toString()))
                selected(kind.target(store.config))
            } catch(_:SecurityException) {
                Toast.makeText(context,"无法保留读写权限，请选择其他目录",Toast.LENGTH_SHORT).show()
            }
        }
    }
    return { picker.launch(null) }
}

@Composable internal fun rememberMediaSave(kind:SaveKind,save:(SaveTarget,String)->Unit):(String)->Unit {
    val sources=rememberSaveSources(kind) { target,urls -> save(target,urls.single()) }
    return { sources(listOf(it)) }
}

@Composable internal fun rememberSaveSources(kind:SaveKind,save:(SaveTarget,List<String>)->Unit):(List<String>)->Unit {
    val context=LocalContext.current
    val store=LocalReaderStore.current ?: remember(context) { PreferenceStore(context) }
    var pending by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val pick=folderPicker(store,kind) { save(it,pending) }
    return { source ->
        val target=kind.target(store.config)
        if(Build.VERSION.SDK_INT<29 && target.tree.isEmpty()) {
            pending=ArrayList(source)
            pick()
        } else save(target,source)
    }
}

@Composable internal fun DownloadSettings(store:PreferenceStore) {
    val context=LocalContext.current
    for(kind in SaveKind.entries) {
        SectionTitle(kind.label)
        val target=kind.target(store.config)
        val pick=folderPicker(store,kind) {}
        SettingRow("${kind.label}保存目录",target.location,pick)
        if(target.tree.isNotEmpty()) SettingRow("恢复默认目录",click={
            store.change(store.config.with(kind.pathKey,""))
        })
        store.OptionRow(kind.option,"防止重复保存${kind.label}","同一目录内跳过已保存的相同文件")
    }
    SectionTitle("下载管理")
    var limit by remember { mutableIntStateOf(MediaDownloads.limit(context)) }
    Choice("同时下载任务数",limit.toString(),listOf("1","2","3","4")) {
        limit=it.toInt()
        MediaDownloads.resize(context,limit)
    }
    val manager=remember { WorkManager.getInstance(context) }
    val tasks by remember(manager) { manager.getWorkInfosByTagFlow(DOWNLOAD_TAG) }.collectAsState(emptyList())
    val active=tasks.filterNot { it.state.isFinished }
    SectionTitle("进行中（${active.size}）")
    if(active.isEmpty()) SettingContent("暂无下载任务","",Modifier) {}
    for(task in active) {
        val percent=task.progress.getInt("percent",-1)
        val status=when {
            task.state==WorkInfo.State.ENQUEUED && task.runAttemptCount>0 -> "等待重试"
            task.state!=WorkInfo.State.RUNNING || percent<0 -> "等待下载或网络连接"
            percent==100 -> "正在保存"
            percent==0 -> "正在处理"
            else -> "已下载 $percent%"
        }
        val title=task.displayName()
        SettingContent(title,status,Modifier) {
            TextButton(onClick={manager.cancelWorkById(task.id)}) { Text("取消",color=Aqua) }
        }
    }
    val recent=tasks.filter { it.state.isFinished }.sortedByDescending { it.displayName().substringAfterLast('_') }.take(5)
    if(recent.isNotEmpty()) SectionTitle("最近任务")
    for(task in recent) {
        val message=task.outputData.getString("message") ?: if(task.state==WorkInfo.State.CANCELLED) "已取消" else "任务结束"
        SettingContent(task.displayName(),message,Modifier) {}
    }
}

private fun WorkInfo.displayName()=tags.firstOrNull { it.startsWith(NAME_TAG) }?.removePrefix(NAME_TAG) ?: "下载任务"
