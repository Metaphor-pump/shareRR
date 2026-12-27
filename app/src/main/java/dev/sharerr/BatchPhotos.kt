package dev.sharerr

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

internal fun Post.album():List<String> {
    fun Post.originals()=media.filterNot { it.video }.map { it.large.ifBlank { it.small } }
        .ifEmpty { fullPics.ifEmpty { pics } }
    return (originals()+repost?.originals().orEmpty()).map(::safeImage).filter(String::isNotEmpty)
}

@Composable internal fun rememberAlbumSave():(List<String>)->Unit {
    val context=LocalContext.current
    return rememberSaveSources(SaveKind.IMAGE) { target,urls -> MediaDownloads.enqueueMany(context,target,urls) }
}

@Composable internal fun SelectPhotos(photos:List<String>,thumbs:List<String>,dismiss:()->Unit,save:(List<String>)->Unit) {
    var selected by remember(photos) { mutableStateOf(photos.indices.toSet()) }
    AlertDialog(onDismissRequest=dismiss,title={
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("选择原图",Modifier.weight(1f))
            TextButton(onClick={ selected=if(selected.size==photos.size) emptySet() else photos.indices.toSet() }) {
                Text(if(selected.size==photos.size) "全不选" else "全选")
            }
        }
    },text={
        LazyVerticalGrid(GridCells.Fixed(3),Modifier.fillMaxWidth().heightIn(max=360.dp),
            verticalArrangement=Arrangement.spacedBy(4.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            items(photos.size) { i ->
                val checked=i in selected
                Box(Modifier.aspectRatio(1f).clickable(role=Role.Checkbox) {
                    selected=if(checked) selected-i else selected+i
                }) {
                    AsyncImage(thumbs.getOrNull(i) ?: photos[i],"第${i+1}张图片",Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                    if(!checked) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=.38f)))
                    Checkbox(checked,null,Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color.White))
                }
            }
        }
    },confirmButton={
        TextButton(enabled=selected.isNotEmpty(),onClick={
            dismiss()
            save(photos.filterIndexed { index,_ -> index in selected })
        }) { Text("保存（${selected.size}）") }
    },dismissButton={TextButton(onClick=dismiss) { Text("取消") }})
}
