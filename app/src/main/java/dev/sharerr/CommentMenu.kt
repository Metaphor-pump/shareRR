package dev.sharerr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.geometry.Rect

private enum class MenuStep { ACTIONS, COPY, SELECT, DELETE, TRANSLATE }

internal fun commentQuote(row: Entry,root: Entry?): String {
    fun quote(item: Entry)=if(item.name.isBlank()) plain(item.text) else "@${item.name}:${plain(item.text)}"
    return if(root==null || root.id==row.id) quote(row) else quote(row)+"//"+quote(root)
}

@Composable internal fun CommentMenu(
    home: HomeModel,model: DetailModel,row: Entry,root: Entry?,origin:Rect?,copy: (String)->Unit,dismiss: ()->Unit
) {
    var step by remember(row.id) { mutableStateOf(MenuStep.ACTIONS) }
    val content=remember(row.text) { plain(row.text) }
    val uid=home.user?.uid
    val own= !uid.isNullOrBlank() && (uid==row.uid || uid==model.post.authorId || uid==root?.uid)
    when(step) {
        MenuStep.ACTIONS -> CommentChoices(dismiss) {
            Choice("回复") {
                dismiss()
                model.compose(Draft(Section.CHILD,row),origin=origin)
            }
            Choice("转发") {
                dismiss()
                model.compose(Draft(Section.REPOST,row),commentQuote(row,root),origin)
            }
            Choice("复制") { step=MenuStep.COPY }
            Choice("投诉") {
                dismiss()
                home.reportComment(row.id)
            }
            if(own) Choice("删除") { step=MenuStep.DELETE }
            Choice("翻译") {step=MenuStep.TRANSLATE}
        }
        MenuStep.COPY -> CommentChoices(dismiss) {
            Choice("复制内容") { dismiss();copy(content) }
            Choice("自由复制") { step=MenuStep.SELECT }
            Choice("复制 @${row.name}") { dismiss();copy(row.name) }
        }
        MenuStep.SELECT -> PageMotion(remember {Any()},back=dismiss,source=origin) {
            Column(Modifier.fillMaxSize().background(Back)) {
                TitleBar("自由复制",LocalExit.current) {
                    ToolIcon(Icons.Outlined.ContentCopy,"复制内容") { copy(content) }
                }
                SelectionContainer(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    Text(content,color=Ink,fontSize=16.sp,lineHeight=26.sp)
                }
            }
        }
        MenuStep.TRANSLATE -> TranslationPanel(content,dismiss)
        MenuStep.DELETE -> AlertDialog(onDismissRequest=dismiss,title={ Text("删除评论") },
            text={ Text("确认删除以下评论？此操作无法撤销。\n\n@${row.name}：$content",maxLines=6,overflow=TextOverflow.Ellipsis) },
            confirmButton={ Row {
                TextButton(onClick={dismiss();home.open("detail/${model.post.id}?cid=${row.id}","删除评论")}) { Text("前往微博") }
                TextButton(onClick={dismiss();model.deleteComment(row,root)}) { Text("确认删除") }
            } },
            dismissButton={ TextButton(onClick=dismiss) { Text("取消") } })
    }
}

@Composable private fun CommentChoices(dismiss: ()->Unit,items: @Composable ColumnScope.()->Unit) {
    Dialog(onDismissRequest=dismiss) {
        Surface(Modifier.widthIn(max=360.dp).fillMaxWidth(),shape=RoundedCornerShape(4.dp),color=CardBg) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical=8.dp),content=items)
        }
    }
}

@Composable private fun Choice(label: String,action: ()->Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(onClick=action)
        .padding(horizontal=24.dp,vertical=10.dp),contentAlignment=Alignment.CenterStart) {
        Text(label,color=Strong,fontSize=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}
