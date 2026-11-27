package me.rerere.fawntavern.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier

/**
 * Hosts the current page immediately while preserving its saveable state across navigation.
 *
 * [contentKey] 必须**每次进入都不同**：详情页退出再进入时，若沿用同一个 key，
 * `rememberSaveableStateHolder` 会把上一次的组合树原样恢复 —— 而组合里的
 * `produceState` 协程早在离开时就被取消了，恢复后不会重启，页面会卡在
 * "加载中"，或者直接失败退出（表现为"点一下闪一下又弹回列表"）。
 *
 * 因此这里给 key 追加一个进入序号：同一个目标再次进入 = 新组合 = 重新加载。
 * 列表页自己用固定的 `SaveableStateProvider("list")` 保存滚动位置，不受此影响。
 */
@Composable
internal fun <T> PageTransition(
    targetState: T,
    modifier: Modifier = Modifier,
    depth: (T) -> Int = { if (it == null) 0 else 1 },
    contentKey: (T) -> Any = { if (it == null) "root" else "page:$it" },
    content: @Composable (T) -> Unit,
) {
    val stateHolder = rememberSaveableStateHolder()
    // 进入序号：目标每次从"空"变成"非空"就 +1，保证同一目标再次进入时是新组合
    var previous by remember { mutableStateOf<T?>(null) }
    var entry by remember { mutableIntStateOf(0) }
    if (targetState != previous) {
        previous = targetState
        if (targetState != null) entry++
    }
    val key = if (targetState == null) "root" else "page:${contentKey(targetState)}#$entry"
    stateHolder.SaveableStateProvider(key) {
        content(targetState)
    }
}
