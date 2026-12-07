package com.mg4.sentrykeeper.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mg4.sentrykeeper.core.data.LogEntry
import com.mg4.sentrykeeper.core.model.KeeperSettings
import com.mg4.sentrykeeper.core.model.ThemeMode
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 车机主界面。布局与用到的 M3 组件见 `design/LAYOUT.md`：
 * TopAppBar（标题 + 主题三段控件 + 关于）→ 两列：左列哨兵卡 / 补开卡 / 使用说明，
 * 右列最近事件（吃满高度，日志内滚）。版本号只在「关于」里显示。
 * 页面 / 卡片内边距 16dp，按钮 40dp 视觉高（48dp 触摸由 M3 提供）。
 */
@Composable
fun KeeperScreen(
    state: KeeperUiState,
    onOpenOnce: () -> Unit = {},
    onToggleKeeper: () -> Unit = {},
    onResumeRearm: () -> Unit = {},
    onThemeChange: (ThemeMode) -> Unit = {},
    onGateToggle: (Boolean) -> Unit = {},
    onThresholdChange: (Int) -> Unit = {},
) {
    var showAbout by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            KeeperTopBar(
                themeMode = state.themeMode,
                onThemeChange = onThemeChange,
                onAbout = { showAbout = true },
            )
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
        ) {
            // 低配小屏车机窗口较矮：左列改为整列滚动、说明卡保持完整高度，避免被压扁
            val compactHeight = maxHeight < 680.dp
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val leftModifier = if (compactHeight) {
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())
                } else {
                    Modifier.weight(1f).fillMaxHeight()
                }
                Column(
                    modifier = leftModifier,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    SentryCard(
                        state = state,
                        onOpenOnce = onOpenOnce,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    KeeperCard(
                        state = state,
                        onToggleKeeper = onToggleKeeper,
                        onResumeRearm = onResumeRearm,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    GateCard(
                        state = state,
                        onGateToggle = onGateToggle,
                        onThresholdChange = onThresholdChange,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    HintCard(
                        modifier = if (compactHeight) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier.fillMaxWidth().weight(1f)
                        },
                        scrollBody = !compactHeight,
                    )
                }
                EventLogCard(
                    entries = state.entries,
                    modifier = Modifier.weight(1.08f).fillMaxHeight(),
                )
            }
        }
    }

    if (showAbout) {
        AboutDialog(onDismiss = { showAbout = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeeperTopBar(
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    onAbout: () -> Unit,
) {
    TopAppBar(
        title = {
            Text(
                text = "哨兵看守",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        actions = {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.padding(end = 8.dp)) {
                ThemeMode.entries.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = mode == themeMode,
                        onClick = { if (mode != themeMode) onThemeChange(mode) },
                        shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                        label = {
                            Text(
                                text = mode.label(),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        },
                    )
                }
            }
            TextButton(
                onClick = onAbout,
                modifier = Modifier.padding(end = 8.dp),
            ) {
                Text("关于", style = MaterialTheme.typography.labelLarge)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    )
}

@Composable
private fun SentryCard(
    state: KeeperUiState,
    onOpenOnce: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val on = state.sentryOn
    val off = state.sentryOff

    val container = when {
        on -> colors.primaryContainer
        off -> colors.errorContainer
        else -> colors.surfaceContainerHighest
    }
    val content = when {
        on -> colors.onPrimaryContainer
        off -> colors.onErrorContainer
        else -> colors.onSurfaceVariant
    }
    val value = when {
        on -> "已开启"
        off -> "已关闭"
        else -> "未知"
    }

    StatusCard(
        modifier = modifier,
        container = container,
        contentColor = content,
        label = "车机 · 哨兵模式",
        value = value,
        valueStyle = MaterialTheme.typography.displayLarge,
        meta = null,
    ) {
        CardButton(
            text = "手动开启一次",
            icon = Icons.Outlined.PowerSettingsNew,
            enabled = !on && !state.gateBlocking,
            filled = false,
            contentColor = when {
                off -> colors.onErrorContainer
                else -> colors.primary
            },
            onClick = onOpenOnce,
        )
    }
}

@Composable
private fun KeeperCard(
    state: KeeperUiState,
    onToggleKeeper: () -> Unit,
    onResumeRearm: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val running = state.running
    val paused = running && state.paused
    val container = if (running && !paused) colors.surfaceContainerHigh else colors.surfaceContainerHighest
    val content = if (running && !paused) colors.onSurface else colors.onSurfaceVariant
    val value = when {
        paused -> "已暂停"
        running -> "已开启"
        else -> "已停止"
    }
    val now = rememberNow(state.nextAttemptAt)
    // 副文本优先级：暂停 > 已拦截 > 其它——暂停时「点「恢复」再试」不能被闸门文案盖掉
    val meta = when {
        paused -> if (state.pauseReason == PAUSE_FREQUENCY) {
            "补开过于频繁 · 点「恢复」再试"
        } else {
            "补开连续无效 · 点「恢复」再试"
        }
        state.gateBlocking -> "通道已接入 · 低电量已拦截"
        !running -> "未运行 · 不会自动补开"
        !state.linked -> "通道连接中…"
        state.nextAttemptAt != null -> "通道已接入 · 下次补开 ${formatRemaining(state.nextAttemptAt, now)}"
        else -> "通道已接入 · 监听已注册"
    }

    StatusCard(
        modifier = modifier,
        container = container,
        contentColor = content,
        label = "本机 · 自动补开",
        value = value,
        valueStyle = MaterialTheme.typography.displaySmall,
        meta = meta,
    ) {
        when {
            paused -> CardButton(
                text = "恢复",
                icon = Icons.Outlined.Refresh,
                enabled = true,
                filled = true,
                contentColor = colors.primary,
                onClick = onResumeRearm,
            )
            running -> CardButton(
                text = "关闭",
                icon = Icons.Outlined.StopCircle,
                enabled = true,
                filled = false,
                contentColor = colors.primary,
                onClick = onToggleKeeper,
            )
            else -> CardButton(
                text = "开启",
                icon = Icons.Outlined.PlayCircle,
                enabled = true,
                filled = true,
                contentColor = colors.primary,
                onClick = onToggleKeeper,
            )
        }
    }
}

/** 与 KeeperController 里的暂停原因字符串保持一致。 */
private const val PAUSE_FREQUENCY = "frequency"

/** M3 Slider 的离散档数：15/20/…/50 共 8 档，steps = 档数 - 2。属界面参数，不是领域常量。 */
private const val GATE_SLIDER_STEPS =
    (KeeperSettings.GATE_THRESHOLD_MAX - KeeperSettings.GATE_THRESHOLD_MIN) /
        KeeperSettings.GATE_THRESHOLD_STEP - 1

/**
 * 低电量不补开卡：容器与补开卡同色（属本机设置）。
 * 标题 + 右侧开关；状态行紧跟标题、排在滑杆之前（矮窗口折叠时先看到「已拦截」）；最后是说明行。
 * 拦截时只有状态行用 error 色，其余文字一律 onSurfaceVariant；不给整卡换容器色、不加图标。
 */
@Composable
private fun GateCard(
    state: KeeperUiState,
    onGateToggle: (Boolean) -> Unit,
    onThresholdChange: (Int) -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val blocked = state.gateBlocking
    // 滑杆先跟手，再写设置仓：不让 DataStore 往返把拇指拽回去
    var sliderValue by remember(state.gateThreshold) {
        mutableFloatStateOf(state.gateThreshold.toFloat())
    }
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = colors.surfaceContainerHigh,
            contentColor = colors.onSurface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "低电量不补开",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = state.gateEnabled,
                    onCheckedChange = onGateToggle,
                )
            }
            Text(
                text = gateStatusText(state),
                style = MaterialTheme.typography.bodyMedium,
                color = if (blocked) colors.error else colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            Slider(
                value = sliderValue,
                onValueChange = {
                    sliderValue = it
                    onThresholdChange(it.roundToInt())
                },
                valueRange = KeeperSettings.GATE_THRESHOLD_MIN.toFloat()..
                    KeeperSettings.GATE_THRESHOLD_MAX.toFloat(),
                steps = GATE_SLIDER_STEPS,
                enabled = state.gateEnabled,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                text = gateSupportText(state),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/**
 * 状态行（与设计预览一致）：读不到 → 闸门关 → 已拦截 → 高于阈值。
 * 已拦截分两句：跌破阈值时写「电量 18% < 20%」；落在滞回带（阈值 ≤ 电量 < 阈值 + 3）时
 * 不能再说「< 阈值」，改写还要回升到哪一档才放行。
 */
private fun gateStatusText(state: KeeperUiState): String {
    val percent = state.socPercent
    val threshold = state.gateThreshold
    return when {
        percent == null -> "电量不可用 · 照常补开"
        !state.gateEnabled -> "电量 ${socValue(percent)}% · 闸门已关，照常补开"
        state.gateBlocking && percent < threshold ->
            "已拦截：电量 ${socValue(percent)}% < $threshold%"
        state.gateBlocking ->
            "已拦截：电量 ${socValue(percent)}% · 回升到 ${threshold + KeeperSettings.GATE_HYSTERESIS_PERCENT}% 自动放行"
        else -> "电量 ${socValue(percent)}% · 高于阈值，正常补开"
    }
}

/**
 * 说明行：被拦时单独说一句「还能去哪开哨兵」（US9）；未拦截 / 闸门关时保留阈值说明
 * （被拦时阈值已经写在状态行里，不重复）。
 */
private fun gateSupportText(state: KeeperUiState): String = when {
    state.gateBlocking -> "需要时可从车机下拉菜单开启哨兵"
    state.gateEnabled ->
        "电量低于 ${state.gateThreshold}% 时不补开（自动与手动都不发）"
    else -> "闸门已关闭，电量不再影响补开"
}

/** 电量数字：整数不显示小数，非整数保留一位。 */
private fun socValue(percent: Float): String =
    if (percent == percent.toInt().toFloat()) {
        percent.toInt().toString()
    } else {
        String.format(Locale.US, "%.1f", percent)
    }

@Composable
private fun StatusCard(
    modifier: Modifier,
    container: Color,
    contentColor: Color,
    label: String,
    value: String,
    valueStyle: TextStyle,
    meta: String?,
    button: @Composable () -> Unit,
) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = container,
            contentColor = contentColor,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = contentColor,
            )
            Text(
                text = value,
                style = valueStyle,
                color = contentColor,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (meta != null) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Box(
                modifier = Modifier
                    .padding(top = 16.dp)
                    .fillMaxWidth(),
            ) {
                button()
            }
        }
    }
}

@Composable
private fun CardButton(
    text: String,
    icon: ImageVector,
    enabled: Boolean,
    filled: Boolean,
    contentColor: Color,
    onClick: () -> Unit,
) {
    val modifier = Modifier.fillMaxWidth().height(40.dp)
    val contentPadding = PaddingValues(horizontal = 24.dp)

    if (filled) {
        Button(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = CircleShape,
            contentPadding = contentPadding,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = CircleShape,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = contentColor),
            contentPadding = contentPadding,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun HintCard(modifier: Modifier, scrollBody: Boolean) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerHighest),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = if (scrollBody) {
                Modifier.fillMaxSize().padding(16.dp)
            } else {
                Modifier.fillMaxWidth().padding(16.dp)
            },
        ) {
            Text(
                text = "使用说明",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
            )
            Spacer(Modifier.height(12.dp))
            if (scrollBody) {
                // 基准窗口：正文在卡内滚动，标题固定
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HINT_ITEMS.forEach { HintItem(it) }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HINT_ITEMS.forEach { HintItem(it) }
                }
            }
        }
    }
}

@Composable
private fun HintItem(text: String) {
    val colors = MaterialTheme.colorScheme
    Row {
        Box(
            modifier = Modifier
                .padding(top = 7.dp)
                .size(6.dp)
                .background(colors.primary, CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurface,
        )
    }
}

/** 使用说明卡文案（与 design/preview/index.html 的「使用说明」卡一致）。 */
private val HINT_ITEMS = listOf(
    "解锁、拉门把手、无钥匙只开后备箱，整车都会关掉哨兵；App 发现后立刻补开。",
    "自动补开按 15s / 40s / 80s / 150s / 5min 退避重试，观测到「已开启」即停。",
    "只申请开启、不主动关闭：停用 App 只停自动补开，不会把哨兵关掉。",
    "连续补开无效会自动暂停；服务重启或下次开机按开关记忆自动恢复。",
    "尾门开着时补开会被整车拒绝；电量很低时补开也可能一直不成功。",
)

@Composable
private fun EventLogCard(entries: List<LogEntry>, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerHighest),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
        ) {
            Text(
                text = "最近事件",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(top = 12.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.surfaceContainerLowest),
            ) {
                if (entries.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Inbox,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = colors.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "暂无事件，等待车机回调",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                } else {
                    val listState = rememberLazyListState()
                    LaunchedEffect(entries) {
                        listState.scrollToItem(entries.lastIndex)
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        items(count = entries.size) { index ->
                            LogLine(entries[index])
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogLine(entry: LogEntry) {
    val colors = MaterialTheme.colorScheme
    val annotated = buildAnnotatedString {
        withStyle(SpanStyle(color = colors.onSurfaceVariant)) {
            append(entry.timestamp)
        }
        append("  ")
        withStyle(SpanStyle(color = colors.onSurface)) {
            append(entry.event)
        }
        if (entry.detail.isNotEmpty()) {
            append("   ")
            withStyle(SpanStyle(color = colors.onSurfaceVariant)) {
                append(entry.detail)
            }
        }
    }
    Text(
        text = annotated,
        style = logTextStyle(),
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun logTextStyle(): TextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 12.sp,
    lineHeight = 18.sp,
)

@Composable
private fun rememberNow(nextAttemptAt: Long?): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(nextAttemptAt) {
        now = System.currentTimeMillis()
        while (nextAttemptAt != null) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    return now
}

private fun formatRemaining(nextAttemptAt: Long, now: Long): String {
    val remain = nextAttemptAt - now
    if (remain <= 0L) return "补开中…"
    val totalSeconds = remain / 1_000L
    return String.format(
        Locale.US,
        "%02d:%02d",
        totalSeconds / 60L,
        totalSeconds % 60L,
    )
}

private fun ThemeMode.label(): String = when (this) {
    ThemeMode.SYSTEM -> "自动"
    ThemeMode.LIGHT -> "浅色"
    ThemeMode.DARK -> "深色"
}

@Preview(name = "Light / unknown", widthDp = 1706, heightDp = 880, showBackground = true)
@Composable
private fun PreviewLight() {
    SentryKeeperTheme(ThemeMode.LIGHT) {
        KeeperScreen(
            state = KeeperUiState(
                running = true,
                linked = false,
                status = -1,
                themeMode = ThemeMode.LIGHT,
                entries = previewEntries(),
                socPercent = 62f,
            ),
        )
    }
}

@Preview(name = "Dark / running", widthDp = 1706, heightDp = 880, showBackground = true)
@Composable
private fun PreviewDark() {
    SentryKeeperTheme(ThemeMode.DARK) {
        KeeperScreen(
            state = KeeperUiState(
                running = true,
                linked = true,
                status = -1,
                themeMode = ThemeMode.DARK,
                entries = previewEntries(),
                nextAttemptAt = System.currentTimeMillis() + 12_000,
                socPercent = 62f,
            ),
        )
    }
}

@Preview(name = "Paused", widthDp = 1706, heightDp = 880, showBackground = true)
@Composable
private fun PreviewPaused() {
    SentryKeeperTheme(ThemeMode.LIGHT) {
        KeeperScreen(
            state = KeeperUiState(
                running = true,
                linked = true,
                status = 2,
                themeMode = ThemeMode.LIGHT,
                entries = previewEntries(),
                paused = true,
                pauseReason = "unstable",
            ),
        )
    }
}

@Preview(name = "Gated", widthDp = 1706, heightDp = 880, showBackground = true)
@Composable
private fun PreviewGated() {
    SentryKeeperTheme(ThemeMode.LIGHT) {
        KeeperScreen(
            state = KeeperUiState(
                running = true,
                linked = true,
                status = 2,
                themeMode = ThemeMode.LIGHT,
                entries = previewEntries(),
                socPercent = 18f,
                gateBlocked = true,
            ),
        )
    }
}

@Preview(name = "Stopped", widthDp = 1706, heightDp = 880, showBackground = true)
@Composable
private fun PreviewStopped() {
    SentryKeeperTheme(ThemeMode.LIGHT) {
        KeeperScreen(
            state = KeeperUiState(
                running = false,
                linked = false,
                status = -1,
                themeMode = ThemeMode.LIGHT,
                entries = previewEntries(),
            ),
        )
    }
}

private fun previewEntries(): List<LogEntry> = listOf(
    LogEntry("15:12:27", "sts", "to=关(2), src=callback", ""),
    LogEntry("15:12:27", "episode_start", "gen=5, plan=15s / 40s / 80s / 150s / 5min", ""),
    LogEntry("15:12:42", "attempt_send", "idx=1, reason=补开第 1 次（callback）", ""),
    LogEntry("15:12:42", "sts", "to=开(1), src=callback", ""),
    LogEntry("15:12:45", "attempt_verify", "idx=1, sts=开(1), ok=true", ""),
)
