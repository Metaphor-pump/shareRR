package dev.sharerr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

@Composable internal fun ActionListDialog(dismiss:()->Unit,items:@Composable ColumnScope.()->Unit) {
    Dialog(onDismissRequest=dismiss) {
        Surface(Modifier.widthIn(max=360.dp).fillMaxWidth(),shape=RoundedCornerShape(4.dp),color=CardBg) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical=8.dp),content=items)
        }
    }
}

@Composable internal fun ActionListItem(label:String,enabled:Boolean=true,action:()->Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min=48.dp)
        .clickable(enabled=enabled,role=Role.Button,onClick=action)
        .padding(horizontal=24.dp,vertical=10.dp),contentAlignment=Alignment.CenterStart) {
        Text(label,color=if(enabled) Strong else Strong.copy(alpha=.38f),fontSize=16.sp,
            lineHeight=22.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}
