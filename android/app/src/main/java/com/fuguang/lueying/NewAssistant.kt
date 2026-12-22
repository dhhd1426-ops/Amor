package com.fuguang.lueying

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** 新建助理的命名卡片：助理列表右上角的 + 打开它。 */
object NewAssistant {
    var open by mutableStateOf(false)
}

/**
 * 画在「我的」卡片层最上面，遮罩才盖得住整页（原型 MR91QxEJ4i8hjXcfnqm2N7）。
 * 弹出卡片用全 App 共用的 [Sheet]：视觉中心，键盘升起时停在键盘上面。确定才新建，然后进她的设置页；取消、点空白、返回都不新建。
 */
@Composable
internal fun NewAssistantHost(nav: MineNav) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun close() {
        focusManager.clearFocus(); keyboard?.hide()
        NewAssistant.open = false
    }
    Sheet(NewAssistant.open, onDismiss = { close() }) {
        var name by remember { mutableStateOf("") }
        val focus = remember { FocusRequester() }
        LaunchedEffect(NewAssistant.open) {
            // 上一次还没收完又打开时，内容没拆掉，这里清空
            if (NewAssistant.open) { name = ""; delay(40); runCatching { focus.requestFocus() } }
        }
        fun done() {
            if (!NewAssistant.open || name.isBlank()) return
            close()
            nav.open(Memory.create(name).id, 0)
        }
        Txt("为助理命名", Page.ink, 16.sp)
        Spacer(Modifier.height(14.dp))
        BasicTextField(
            value = name, onValueChange = { name = it.replace("\n", "").take(20) }, singleLine = true,
            textStyle = TextStyle(fontFamily = Sans, color = Page.ink, fontSize = 16.sp, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(Skin.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().background(Skin.well(.22f), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 13.dp)) { inner() }
            },
        )
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetButton("取消", false, Modifier.weight(1f)) { close() }
            SheetButton("确定", true, Modifier.weight(1f), enabled = name.isNotBlank()) { done() }
        }
    }
}
