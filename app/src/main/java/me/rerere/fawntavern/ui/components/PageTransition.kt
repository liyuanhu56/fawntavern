package me.rerere.fawntavern.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/**
 * Hosts the current page immediately while preserving its saveable state across navigation.
 *
 * [contentKey] 必须**每次进入都不同**：详情页退出再进入时，若沿用同一个 key，
 * `rememberSaveableStateHolder` 会把上一次的组合树原样恢复 —— 而组合里的
 * `produceState` 协程早在离开时就被取消了，恢复后不会重启，页面会卡在
 * "加载中"，或者直接失败退出（表现为"点一下闪一下又弹回列表"）。
 *
 * 因此给 key 追加一个进入序号：同一个目标再次进入 = 新组合 = 重新加载。
 * 序号与"上一次的目标"都用 [rememberSaveable] 存：
 * - 退出再进入：目标从 null 变回非 null → 序号 +1 → 新组合（修掉复用问题）
 * - 进程重建（Activity 重建）：目标一直非 null，`previous` 没变 → 序号不变 →
 *   key 不变 → 草稿照常恢复（EditorRestorationTest 覆盖这条）
 *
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
    // 上一次的目标与进入序号都用 saveable：进程重建后保持不变，
    // 只有"真正退出再进入"才会让序号 +1。
    var previousName by rememberSaveable { mutableStateOf<String?>(null) }
    var entry by rememberSaveable { mutableIntStateOf(0) }
    val currentName = contentKey(targetState).toString()
    if (currentName != previousName) {
        previousName = currentName
        if (targetState != null) entry++
    }
    val key = if (targetState == null) "root" else "page:$currentName#$entry"
    stateHolder.SaveableStateProvider(key) {
        content(targetState)
    }
}
