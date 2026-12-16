package com.fuguang.lueying

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 底部标签「作品」（Shell.kt）：网页、动画、动效、幻灯片、文档和画板，新的在前；点一件全屏看。以前是侧栏里升起来的一层。 */
@Composable
internal fun WorksTab(onOpen: (String) -> Unit, onNewBoard: () -> Unit) {
    val ids = remember(Works.version) { Works.list().map { it.id } }
    val tabs = shellBottom()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().shellFade().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = tabs + 48.dp)) {
            Pressable(onNewBoard, Modifier.align(Alignment.End), label = "新建画板") {
                Txt("新建画板", Page.ink, 13.sp, Modifier.padding(10.dp))
            }
            if (ids.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(top = 60.dp), contentAlignment = Alignment.Center) {
                    Txt("还没有作品。让她画点什么、做个页面，就会出现在这里。", Page.muted, 13.sp, lineHeight = 22.sp)
                }
            } else WorkCards(ids, onOpen)
        }
    }
}
