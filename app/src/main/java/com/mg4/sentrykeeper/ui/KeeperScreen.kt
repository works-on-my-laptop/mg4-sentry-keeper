package com.mg4.sentrykeeper.ui

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SyncDisabled
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mg4.sentrykeeper.BuildConfig
import com.mg4.sentrykeeper.R
import com.mg4.sentrykeeper.core.data.EventCodec
import com.mg4.sentrykeeper.core.data.LogEntry
import com.mg4.sentrykeeper.core.model.FactTone
import com.mg4.sentrykeeper.core.model.HeroIcon
import com.mg4.sentrykeeper.core.model.KeeperSettings
import com.mg4.sentrykeeper.core.model.SentryFact
import com.mg4.sentrykeeper.core.model.SentryStatus
import com.mg4.sentrykeeper.core.model.WatchingInput
import com.mg4.sentrykeeper.core.model.WatchingView
import com.mg4.sentrykeeper.ui.theme.KeeperShapes
import com.mg4.sentrykeeper.ui.theme.SentryPanelColors
import com.mg4.sentrykeeper.ui.theme.sentryPanelColors
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * 界面壳：144dp 顶栏（品牌 + 五个目的地）+ 内容区五个顶层页面。
 * 导航只改 `KeeperUiState.page`，不引导航库；Android 返回键在次页面回到看守状态
 * （车机没有返回键，但模拟器 / 手机有，不能把人困在次页面）。
 *
 * 间距：顶栏左右 104；内容区左右 104、上 56、下 80，页头 → 40 → 内容。
 * 颜色 / 字阶只取 MaterialTheme 的 token；形状取 `ui/theme` 的 KeeperShapes 与
 * MaterialTheme.shapes（面板 48、卡片 32），导航 pill full。
 */
@Composable
fun KeeperScreen(
    state: KeeperUiState,
    onToggleEnabled: () -> Unit = {},
    onResumeRearm: () -> Unit = {},
    onGateToggle: (Boolean) -> Unit = {},
    onThresholdChange: (Int) -> Unit = {},
    onNavigate: (AppPage) -> Unit = {},
) {
    BackHandler(enabled = state.page != AppPage.WATCHING) {
        onNavigate(AppPage.WATCHING)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        TopBar(selected = state.page, onNavigate = onNavigate)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 104.layoutDp)
                .padding(top = 56.layoutDp, bottom = 80.layoutDp),
        ) {
            PageHeader(state.page.label)
            Spacer(Modifier.height(40.layoutDp))
            when (state.page) {
                AppPage.WATCHING -> WatchingPage(
                    state,
                    onToggleEnabled,
                    onResumeRearm,
                    Modifier.weight(1f),
                )
                AppPage.ACTIVITY -> ActivityPage(state.entries, Modifier.weight(1f))
                AppPage.SETTINGS -> SettingsPage(
                    state = state,
                    onGateToggle = onGateToggle,
                    onThresholdChange = onThresholdChange,
                    modifier = Modifier.weight(1f),
                )
                AppPage.HELP -> HelpPage(Modifier.weight(1f))
                AppPage.ABOUT -> AboutPage(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PageHeader(title: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.layoutDp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/**
 * 144dp 顶栏：左侧品牌（72dp 圆形 primary 底 + 盾牌 + 应用名），右侧五个目的地 pill，
 * 底部 `outlineVariant` 分隔线。选中项用 `secondaryContainer` 并以 selectable 暴露
 * selected 语义与 Tab 角色；未选文字 / 图标用 `onSurfaceVariant`。
 */
@Composable
private fun TopBar(selected: AppPage, onNavigate: (AppPage) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = maxOf(48.dp, 144.layoutDp))
                .padding(horizontal = 104.layoutDp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(72.layoutDp)
                    .background(colors.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Shield,
                    contentDescription = null,
                    tint = colors.onPrimary,
                    modifier = Modifier.size(42.layoutDp),
                )
            }
            Spacer(Modifier.width(24.layoutDp))
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface,
            )
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(16.layoutDp)) {
                AppPage.entries.forEach { page ->
                    NavPill(
                        page = page,
                        selected = page == selected,
                        onClick = { onNavigate(page) },
                    )
                }
            }
        }
        HorizontalDivider(thickness = 2.layoutDp, color = colors.outlineVariant)
    }
}

/** 顶栏一个目的地：80dp 高、左右 32dp padding、36dp 图标 + 文字，整 pill 可点。 */
@Composable
private fun NavPill(page: AppPage, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val content = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
    Row(
        modifier = Modifier
            .heightIn(min = maxOf(48.dp, 80.layoutDp))
            .clip(CircleShape)
            .then(
                if (selected) Modifier.background(colors.secondaryContainer) else Modifier,
            )
            .selectable(selected = selected, onClick = onClick, role = Role.Tab)
            .padding(horizontal = 32.layoutDp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.layoutDp),
    ) {
        Icon(
            imageVector = page.icon(),
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(36.layoutDp),
        )
        Text(
            text = page.label,
            style = MaterialTheme.typography.bodyMedium,
            color = content,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

private fun AppPage.icon(): ImageVector = when (this) {
    AppPage.WATCHING -> Icons.Outlined.Shield
    AppPage.ACTIVITY -> Icons.Outlined.History
    AppPage.SETTINGS -> Icons.Outlined.Settings
    AppPage.HELP -> Icons.AutoMirrored.Outlined.HelpOutline
    AppPage.ABOUT -> Icons.Outlined.Info
}

@Composable
private fun WatchingPage(
    state: KeeperUiState,
    onToggleEnabled: () -> Unit,
    onResumeRearm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val now = tickingNow(state.nextAttemptAt)
    val view = WatchingView.from(state.toWatchingInput(now))

    // 纵向可滚：小屏或字体放大时双栏 / 不可用面板完整可达，不裁切。
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        if (view.showCards) {
            Dashboard(
                view = view,
                enabled = state.enabled,
                onToggleEnabled = onToggleEnabled,
                onResumeRearm = onResumeRearm,
            )
        } else {
            UnavailablePanel(
                view = view,
                enabled = state.enabled,
                onToggleEnabled = onToggleEnabled,
            )
        }
    }
}

/** 界面状态 → 展示模型输入。只做字段搬运，判定全在 `WatchingView`。 */
private fun KeeperUiState.toWatchingInput(nowMillis: Long): WatchingInput = WatchingInput(
    enabled = enabled,
    linked = linked,
    status = status,
    paused = paused,
    pauseReason = pauseReason,
    gateEnabled = gateEnabled,
    gateThreshold = gateThreshold,
    socPercent = socPercent,
    gateBlocked = gateBlocked,
    nextAttemptAt = nextAttemptAt,
    attemptIndex = attemptIndex,
    // 统计只透传：格式化（今天 / 跨天、0 次、今日暂无成功）在 ViewModel 里由最后一个成功时刻算好。
    lastRearmLabel = lastRearmLabel,
    lastRearmSubtitle = lastRearmSubtitle,
    todayCountLabel = todayCountLabel,
    todayCountSubtitle = todayCountSubtitle,
    nowMillis = nowMillis,
)

/**
 * 倒计时的走秒：只在有下一次尝试时每秒推进一次，没有倒计时就不 tick；
 * 到达或越过下一次尝试时刻即停（到期那一帧先更新一次），不再无界走秒。
 * 文案仍由 `WatchingView` 按 `nextAttemptAt - now` 算出，这里不判断状态。
 */
@Composable
private fun tickingNow(nextAttemptAt: Long?): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(nextAttemptAt) {
        val target = nextAttemptAt ?: return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            if (now >= target) break
            delay(1_000)
        }
    }
    return now
}

/**
 * 通道就绪时的双栏：左哨兵主面板（3 份宽）+ 右栏（2 份宽，自动补开 / 动力电池 / 补开统计）。
 *
 * Row 用 `IntrinsicSize.Min` 取两栏自然高度的较高者再以 `heightIn(min = 832dp)` 兜底：
 * 右栏 `fillMaxHeight`、自动补开卡 `weight(1f)` 因此能拉齐到同一高度，字体放大时
 * Row 跟着内容长高，外层纵向滚动接住，不用固定高度硬裁。
 */
@Composable
private fun Dashboard(
    view: WatchingView,
    enabled: Boolean,
    onToggleEnabled: () -> Unit,
    onResumeRearm: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 832.layoutDp)
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(24.layoutDp),
    ) {
        SentryPanel(
            fact = view.sentry,
            modifier = Modifier
                .weight(3f)
                .fillMaxHeight(),
        )
        Column(
            modifier = Modifier
                .weight(2f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(16.layoutDp),
        ) {
            AutomationCard(
                view = view,
                enabled = enabled,
                onToggleEnabled = onToggleEnabled,
                onResumeRearm = onResumeRearm,
                modifier = Modifier.weight(1f),
            )
            BatteryCard(view = view)
            StatsCard(view = view)
        }
    }
}

/**
 * 哨兵主面板：48dp 圆角、72dp padding、左下文案，小标签 + `displayLarge` 状态 + 副文。
 * 三态只有 role 色：已开启走 [sentryPanelColors]，已关闭 `errorContainer`，
 * 未知 `surfaceContainer` 中性色。右上同心圆 plate 纯装饰、溢出由面板裁剪。
 */
@Composable
private fun SentryPanel(fact: SentryFact, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val onColors = sentryPanelColors(colors)
    val panelColors = when (fact.tone) {
        FactTone.ON -> onColors
        FactTone.OFF -> SentryPanelColors(colors.errorContainer, colors.onErrorContainer)
        FactTone.UNKNOWN -> SentryPanelColors(colors.surfaceContainer, colors.onSurface)
    }
    val panelColor = panelColors.container
    val content = panelColors.content
    val subtitle = when (fact.tone) {
        FactTone.ON -> stringResource(R.string.sentry_on_subtitle)
        FactTone.OFF -> stringResource(R.string.sentry_off_subtitle)
        FactTone.UNKNOWN -> stringResource(R.string.sentry_unknown_subtitle)
    }
    val shape = KeeperShapes.panel(LocalLayoutScale.current)

    Surface(
        modifier = modifier,
        shape = shape,
        color = panelColor,
        contentColor = content,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape),
        ) {
            Plate(
                icon = Icons.Outlined.Shield,
                tint = content,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 80.layoutDp, y = (-80).layoutDp),
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(72.layoutDp),
                verticalArrangement = Arrangement.Bottom,
            ) {
                Text(
                    text = stringResource(R.string.sentry_mode_label),
                    style = MaterialTheme.typography.titleMedium,
                    color = content,
                )
                Spacer(Modifier.height(16.layoutDp))
                Text(
                    text = fact.label,
                    style = MaterialTheme.typography.displayLarge,
                    color = content,
                )
                Spacer(Modifier.height(24.layoutDp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyLarge,
                    color = content,
                )
            }
        }
    }
}

/**
 * 同心圆装饰 plate：三层低透明圆环 + 中心圆底，中间是细盾（或电源 / 同步图标）。
 * 纯装饰，图标 `contentDescription = null` 不进语义树；外框 800dp 方圆小于面板
 * 最小高 832dp，靠右上对齐 + 负 offset 溢出面板边缘，溢出部分由面板 48dp 圆角裁剪。
 */
@Composable
private fun Plate(icon: ImageVector, tint: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(800.layoutDp),
        contentAlignment = Alignment.Center,
    ) {
        listOf(1f, 0.82f, 0.64f).forEach { fraction ->
            Box(
                Modifier
                    .fillMaxSize(fraction)
                    .border(2.layoutDp, tint.copy(alpha = 0.20f), CircleShape),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize(0.46f)
                .background(tint.copy(alpha = 0.12f), CircleShape)
                .border(2.layoutDp, tint.copy(alpha = 0.32f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(200.layoutDp),
            )
        }
    }
}

/** 唯一的「自动补开」开关：语义带名称，选中状态由 checked 暴露，启停走现有回调。 */
@Composable
private fun AutoRearmSwitch(enabled: Boolean, onToggleEnabled: () -> Unit) {
    val label = stringResource(R.string.auto_rearm_label)
    Switch(
        checked = enabled,
        onCheckedChange = { onToggleEnabled() },
        modifier = Modifier.semantics { contentDescription = label },
    )
}

/**
 * 不可用态整幅面板（看守已关闭 / 正在连接）：中性 `surfaceContainer`，
 * 左上「自动补开」+ 开关，底部状态大标题 + 副文（文案来自 [WatchingView]），
 * 右上 plate 装饰用 `primary`。不显示哨兵 / 电量 / 统计，也没有重试或手动补开入口。
 */
@Composable
private fun UnavailablePanel(
    view: WatchingView,
    enabled: Boolean,
    onToggleEnabled: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = KeeperShapes.panel(LocalLayoutScale.current)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 832.layoutDp),
        shape = shape,
        color = colors.surfaceContainer,
        contentColor = colors.onSurface,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape),
        ) {
            Plate(
                icon = if (enabled) Icons.Outlined.Sync else Icons.Outlined.PowerSettingsNew,
                tint = colors.primary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-56).layoutDp, y = (-44).layoutDp),
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(72.layoutDp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(32.layoutDp),
                ) {
                    Text(
                        text = stringResource(R.string.auto_rearm_label),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                    )
                    AutoRearmSwitch(enabled = enabled, onToggleEnabled = onToggleEnabled)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = view.heroTitle,
                    style = MaterialTheme.typography.displayLarge,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(24.layoutDp))
                Text(
                    text = view.heroSubtitle,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

/** 卡头圆形标记：64dp、`CircleShape`、`secondaryContainer` 底、36dp `onSecondaryContainer` 图标。 */
@Composable
private fun MarkBadge(icon: ImageVector) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(64.layoutDp)
            .background(colors.secondaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.onSecondaryContainer,
            modifier = Modifier.size(36.layoutDp),
        )
    }
}

/**
 * 自动补开卡（右栏第一张）：标头 = 64dp `secondaryContainer` 圆形 mark + 标题 + 唯一开关，
 * 正文 = 状态（`headlineMedium`，来自 [WatchingView]）+ 副文。失败保护时保留 filled
 * 「恢复自动补开」按钮接现有回调。卡高由右栏 `weight(1f)` 拉齐，内容靠上。
 */
@Composable
private fun AutomationCard(
    view: WatchingView,
    enabled: Boolean,
    onToggleEnabled: () -> Unit,
    onResumeRearm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainer,
        contentColor = colors.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 40.layoutDp, vertical = 36.layoutDp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MarkBadge(icon = view.heroIcon.imageVector())
                Spacer(Modifier.width(24.layoutDp))
                Text(
                    text = stringResource(R.string.auto_rearm_label),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                Spacer(Modifier.weight(1f))
                AutoRearmSwitch(enabled = enabled, onToggleEnabled = onToggleEnabled)
            }
            Spacer(Modifier.height(20.layoutDp))
            Text(
                text = view.heroTitle,
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
            )
            Spacer(Modifier.height(8.layoutDp))
            Text(
                text = view.heroSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            if (view.showResume) {
                Spacer(Modifier.height(20.layoutDp))
                Button(
                    onClick = onResumeRearm,
                    shape = CircleShape,
                    modifier = Modifier.heightIn(min = maxOf(48.dp, 64.layoutDp)),
                ) {
                    Text(
                        text = stringResource(R.string.resume_rearm),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

/**
 * 动力电池卡（右栏第二张）：电池图标 + 「动力电池」+ 右侧电量，只读电量条 + 底部副文，
 * 数值 / 副文 / 条进度全搬 [WatchingView]（条只认 `socFraction`，不从文案反解析）。
 * 无读数（`socFraction == null`）时不画条、`—` 与图标用中性 `onSurfaceVariant`；
 * 有效 0% 是 `0f`，仍画条（进度 0）且显示「0%」。警示色沿用 `socWarn`（`error`）。
 */
@Composable
private fun BatteryCard(view: WatchingView, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val fraction = view.socFraction
    val accent = when {
        fraction == null -> colors.onSurfaceVariant
        view.socWarn -> colors.error
        else -> colors.primary
    }

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 40.layoutDp, vertical = 32.layoutDp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.BatteryStd,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(36.layoutDp),
                )
                Spacer(Modifier.width(16.layoutDp))
                Text(
                    text = stringResource(R.string.battery_label),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = view.socLabel,
                    style = MaterialTheme.typography.headlineMedium,
                    color = accent,
                    maxLines = 1,
                )
            }
            if (fraction != null) {
                Spacer(Modifier.height(20.layoutDp))
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(16.layoutDp),
                    color = accent,
                    trackColor = colors.surfaceContainerHighest,
                )
                Spacer(Modifier.height(16.layoutDp))
            }
            Text(
                text = view.socSubtitle,
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** 补开统计卡（右栏第三张）：上次补开 / 今日补开两栏，中间 `outlineVariant` 竖线，文案全搬现有数据。 */
@Composable
private fun StatsCard(view: WatchingView, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max)
                .padding(horizontal = 40.layoutDp, vertical = 32.layoutDp),
        ) {
            StatBlock(
                label = stringResource(R.string.last_rearm_label),
                value = view.lastRearmLabel,
                subtitle = view.lastRearmSubtitle,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier
                    .width(2.layoutDp)
                    .fillMaxHeight()
                    .background(colors.outlineVariant),
            )
            StatBlock(
                label = stringResource(R.string.today_rearm_label),
                value = view.todayCountLabel,
                subtitle = view.todayCountSubtitle,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 40.layoutDp),
            )
        }
    }
}

/** 统计一栏：标签 + 数值（`headlineMedium`，单行）+ 副文。 */
@Composable
private fun StatBlock(label: String, value: String, subtitle: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme

    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurface,
        )
        Spacer(Modifier.height(8.layoutDp))
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.layoutDp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant,
        )
    }
}

private fun HeroIcon.imageVector(): ImageVector = when (this) {
    HeroIcon.SYNC -> Icons.Outlined.Sync
    HeroIcon.SYNC_DISABLED -> Icons.Outlined.SyncDisabled
    HeroIcon.PAUSE -> Icons.Outlined.Pause
    HeroIcon.BATTERY_ALERT -> Icons.Outlined.BatteryAlert
}

/**
 * 最近活动：原始排错日志，一行一条，最新在前；不做中文映射、不分组、不标色、不汇总。
 *
 * 卡头 = 64dp `secondaryContainer` 圆形 mark（History）+「原始事件」+ 右对齐的
 * 「最新记录在前」；卡片 32dp 圆角、`surfaceContainerLow`，左右 48dp / 上 32dp /
 * 下 40dp padding。列表区纵向由 [LazyColumn] 独立滚动；
 * 横向所有行共享同一个 [ScrollState]，任一行横滑时全体同步横移，超宽单行可读到
 * 行末。卡片宽度仍是可用宽度（`fillMaxWidth`），横向溢出只在列表区内，不撑破
 * 外层 `weight(1f)` 高度、顶栏在内容区之外保持可达。
 */
@Composable
private fun ActivityPage(entries: List<LogEntry>, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    // 全列表共享一个横向滚动状态：每行接同一个实例，横滑任意一行全体同步。
    val horizontalScrollState = rememberScrollState()
    // 落盘顺序是从旧到新，日志页要最新在前；这里只是反转视图，不重新排序、也不滚到底部。
    val rows = remember(entries) { entries.asReversed() }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 48.layoutDp)
                .padding(top = 32.layoutDp, bottom = 40.layoutDp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MarkBadge(icon = Icons.Outlined.History)
                Spacer(Modifier.width(24.layoutDp))
                Text(
                    text = stringResource(R.string.activity_raw_events),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.activity_latest_first),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(24.layoutDp))
            if (rows.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.activity_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    itemsIndexed(rows) { index, entry ->
                        ActivityRow(entry, horizontalScrollState)
                        if (index != rows.lastIndex) {
                            HorizontalDivider(color = colors.outlineVariant)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 一行两段：时间 `MM-DD HH:MM:SS` 用 `onSurfaceVariant`、正文 `event  detail` 用 `onSurface`，
 * 一眼能分清「什么时候」和「发生了什么」。
 *
 * 两段都来自 [EventCodec] 的展示函数（拼出来就是活动页的那一整行），等宽、单行不换行、
 * 不省略号：横向滚动容器里按内容宽排布，超宽部分横滑到行末才看得到。时间与正文间距 48dp，
 * 行内左右 24dp / 上下 18dp padding。
 * 每行接同一个 [horizontalScrollState]，所以任一行横滑时所有行同步横移。
 */
@Composable
private fun ActivityRow(entry: LogEntry, horizontalScrollState: ScrollState) {
    val colors = MaterialTheme.colorScheme
    val mono = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace)
    Row(
        modifier = Modifier
            .horizontalScroll(horizontalScrollState)
            .padding(horizontal = 24.layoutDp, vertical = 18.layoutDp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = EventCodec.displayTime(entry),
            style = mono,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
        Spacer(Modifier.width(48.layoutDp))
        Text(
            text = EventCodec.displayBody(entry),
            style = mono,
            color = colors.onSurface,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

@Composable
private fun SettingsPage(
    state: KeeperUiState,
    onGateToggle: (Boolean) -> Unit,
    onThresholdChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        GateSettingsCard(
            gateEnabled = state.gateEnabled,
            threshold = state.gateThreshold,
            onGateToggle = onGateToggle,
            onThresholdChange = onThresholdChange,
        )
    }
}

/**
 * 低电量保护卡：标头行（64dp `secondaryContainer` 圆形 mark + 标题 + 开关）+ 说明，
 * 下方阈值区（分隔线 + 「保护阈值」标签 / 当前值 + 滑杆 + 两端标尺）。
 *
 * 滑杆值先跟手、再写设置仓（`onThresholdChange`），不让 DataStore 往返把拇指拽回去；
 * 当前值与滑杆的 `stateDescription` 都跟手显示整数百分比。保护关闭时滑杆禁用、
 * 阈值区整体半透明，已存阈值保留不动（重新开启即恢复）。开关与滑杆的语义都带名称，
 * 滑杆另带当前百分比，M3 默认的范围语义不覆盖。
 */
@Composable
private fun GateSettingsCard(
    gateEnabled: Boolean,
    threshold: Int,
    onGateToggle: (Boolean) -> Unit,
    onThresholdChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var sliderValue by remember { mutableFloatStateOf(threshold.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(threshold) {
        if (!dragging) {
            sliderValue = threshold.toFloat()
        }
    }
    val gateLabel = stringResource(R.string.settings_gate_title)
    val thresholdLabel = stringResource(R.string.settings_threshold_label)
    val percent = "${sliderValue.roundToInt()}%"

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(horizontal = 48.layoutDp, vertical = 56.layoutDp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 48.layoutDp),
                verticalArrangement = Arrangement.spacedBy(24.layoutDp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MarkBadge(icon = Icons.Outlined.BatteryStd)
                    Spacer(Modifier.width(24.layoutDp))
                    Text(
                        text = gateLabel,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(24.layoutDp))
                    Switch(
                        checked = gateEnabled,
                        onCheckedChange = onGateToggle,
                        modifier = Modifier.semantics { contentDescription = gateLabel },
                    )
                }
                Text(
                    text = stringResource(R.string.settings_gate_detail),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            VerticalDivider(
                modifier = Modifier.fillMaxHeight(),
                thickness = 2.layoutDp,
                color = colors.outlineVariant,
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 48.layoutDp)
                    .alpha(if (gateEnabled) 1f else 0.55f),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = thresholdLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.weight(1f))
                    // 当前值跟着拇指走（不是等 DataStore 回写），等宽数字避免拖动时宽度抖动。
                    Text(
                        text = percent,
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        color = colors.primary,
                    )
                }
                Spacer(Modifier.height(12.layoutDp))
                Slider(
                    value = sliderValue,
                    onValueChange = {
                        dragging = true
                        sliderValue = it
                        onThresholdChange(it.roundToInt())
                    },
                    onValueChangeFinished = {
                        dragging = false
                    },
                    valueRange = KeeperSettings.GATE_THRESHOLD_MIN.toFloat()..
                        KeeperSettings.GATE_THRESHOLD_MAX.toFloat(),
                    steps = GATE_SLIDER_STEPS,
                    enabled = gateEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            contentDescription = thresholdLabel
                            stateDescription = percent
                        },
                )
                Spacer(Modifier.height(12.layoutDp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${KeeperSettings.GATE_THRESHOLD_MIN}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        text = "${KeeperSettings.GATE_THRESHOLD_MAX}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** 滑杆的中间档数：15–50 步长 5 一共 8 档，去掉两端正好 6 个刻度。 */
private const val GATE_SLIDER_STEPS =
    (KeeperSettings.GATE_THRESHOLD_MAX - KeeperSettings.GATE_THRESHOLD_MIN) /
        KeeperSettings.GATE_THRESHOLD_STEP - 1

/**
 * 使用说明：三张卡纵列（间距 16），整页纵向可滚，字体放大时看完整。
 * 每张 = 64dp `secondaryContainer` 圆形 mark + 标题 + 正文，卡片 32dp 圆角、
 * `surfaceContainerLow`、48dp padding。
 * 文案写清：自动补开含车机通知栏手动入口与关闭看守的影响、低电量恢复线、
 * 失败保护的原因与恢复入口（车机通知栏不在此处给跳转，只说明入口）。
 */
@Composable
private fun HelpPage(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.layoutDp),
    ) {
        HelpCard(
            icon = Icons.Outlined.Shield,
            title = stringResource(R.string.help_auto_rearm_title),
            body = stringResource(R.string.help_auto_rearm_body),
        )
        HelpCard(
            icon = Icons.Outlined.BatteryStd,
            title = stringResource(R.string.help_battery_title),
            body = stringResource(R.string.help_battery_body),
        )
        HelpCard(
            icon = Icons.Outlined.Sync,
            title = stringResource(R.string.help_failure_title),
            body = stringResource(R.string.help_failure_body),
        )
    }
}

/** 使用说明一张卡：mark 在左上，标题 `titleMedium`、正文 `bodyMedium`，标题到正文 12。 */
@Composable
private fun HelpCard(icon: ImageVector, title: String, body: String) {
    val colors = MaterialTheme.colorScheme

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(48.layoutDp),
            horizontalArrangement = Arrangement.spacedBy(32.layoutDp),
            verticalAlignment = Alignment.Top,
        ) {
            MarkBadge(icon = icon)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(12.layoutDp))
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.widthIn(max = 1536.layoutDp),
                )
            }
        }
    }
}

/**
 * 关于：两卡并排（权重 2/3、间距 24），整页纵向可滚，字体放大时看完整。
 * 左 = 应用身份卡，右 = 构建信息卡。
 */
@Composable
private fun AboutPage(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(24.layoutDp),
            verticalAlignment = Alignment.Top,
        ) {
            AppIdentityCard(modifier = Modifier.weight(2f))
            BuildInfoCard(modifier = Modifier.weight(3f))
        }
    }
}

/**
 * 应用身份卡：`secondaryContainer` 底、64dp padding，内容纵向居中：
 * 112dp `primary` 圆形 mark（Filled 盾牌 64dp、onPrimary）+ 应用名（`headlineLarge`）
 * + 副文（`bodyMedium`，颜色继承 `onSecondaryContainer`）。
 */
@Composable
private fun AppIdentityCard(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme

    Surface(
        modifier = modifier.fillMaxHeight(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.secondaryContainer,
        contentColor = colors.onSecondaryContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(64.layoutDp),
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(112.layoutDp)
                    .background(colors.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Shield,
                    contentDescription = null,
                    tint = colors.onPrimary,
                    modifier = Modifier.size(64.layoutDp),
                )
            }
            Spacer(Modifier.height(24.layoutDp))
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineLarge,
                color = colors.onSecondaryContainer,
            )
            Spacer(Modifier.height(24.layoutDp))
            Text(
                text = stringResource(R.string.about_tagline),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSecondaryContainer,
            )
        }
    }
}

/**
 * 构建信息卡：`surfaceContainerLow`、左右 48dp / 上下 24dp padding，五行 =
 * 版本 / 构建时间 / 提交 / 开源许可 / 仓库。版本、构建时间、提交都来自
 * `BuildConfig`（构建期注入），界面里不写死；许可与仓库地址在 strings.xml。
 */
@Composable
private fun BuildInfoCard(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 48.layoutDp, vertical = 24.layoutDp),
        ) {
            AboutInfoRow(
                label = stringResource(R.string.about_version_label),
                value = "${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）",
            )
            HorizontalDivider(color = colors.outlineVariant)
            AboutInfoRow(
                label = stringResource(R.string.about_build_time_label),
                value = BuildConfig.BUILD_TIME,
            )
            HorizontalDivider(color = colors.outlineVariant)
            AboutInfoRow(
                label = stringResource(R.string.about_commit_label),
                value = BuildConfig.GIT_COMMIT,
                mono = true,
            )
            HorizontalDivider(color = colors.outlineVariant)
            AboutInfoRow(
                label = stringResource(R.string.about_license_label),
                value = stringResource(R.string.about_license),
            )
        }
    }
}

/**
 * 构建信息一行：标签固定 140 列（`onSurfaceVariant`），值吃满剩余宽度（`onSurface`），
 * 行高至少 96、上下 16 padding；值可以换行，较长的构建值可换行。
 */
@Composable
private fun AboutInfoRow(label: String, value: String, mono: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val textStyle = MaterialTheme.typography.bodyMedium
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 96.layoutDp)
            .padding(vertical = 16.layoutDp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = textStyle,
            color = colors.onSurfaceVariant,
            modifier = Modifier.width(140.layoutDp),
        )
        Spacer(Modifier.width(24.layoutDp))
        Text(
            text = value,
            style = if (mono) textStyle.copy(fontFamily = FontFamily.Monospace) else textStyle,
            color = colors.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Preview(name = "看守状态", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewWatching() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(
                enabled = true,
                running = true,
                linked = true,
                status = SentryStatus.ON,
                socPercent = 62f,
                lastSuccessAt = 1_766_000_000_000L,
                successCountToday = 3,
                lastRearmLabel = "15:12",
                lastRearmSubtitle = "整车已接受",
                todayCountLabel = "3 次",
                todayCountSubtitle = "全部成功",
            ),
        )
    }
}

@Preview(name = "看守已关闭", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewWatchingDisabled() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(enabled = false),
        )
    }
}

@Preview(name = "正在连接", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewWatchingConnecting() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(enabled = true, linked = false),
        )
    }
}

@Preview(name = "设置", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewSettings() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(
                page = AppPage.SETTINGS,
                enabled = true,
                gateEnabled = true,
                gateThreshold = KeeperSettings.GATE_THRESHOLD_DEFAULT,
            ),
        )
    }
}

@Preview(name = "设置（保护关闭）", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewSettingsGateDisabled() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(
                page = AppPage.SETTINGS,
                enabled = true,
                gateEnabled = false,
                gateThreshold = 35,
            ),
        )
    }
}

@Preview(name = "正在补开", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewWatchingRearming() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(
                enabled = true,
                running = true,
                linked = true,
                status = SentryStatus.OFF,
                socPercent = 62f,
                nextAttemptAt = System.currentTimeMillis() + 11_000L,
                attemptIndex = 1,
            ),
        )
    }
}

@Preview(name = "失败暂停", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewWatchingPaused() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(
                enabled = true,
                running = true,
                linked = true,
                status = SentryStatus.OFF,
                socPercent = 62f,
                paused = true,
                pauseReason = "unstable",
            ),
        )
    }
}

@Preview(name = "电量读不到", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewWatchingNoSoc() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(
                enabled = true,
                running = true,
                linked = true,
                status = SentryStatus.ON,
                socPercent = null,
            ),
        )
    }
}

@Preview(name = "低电量暂停", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewWatchingGatePaused() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(
                enabled = true,
                running = true,
                linked = true,
                status = SentryStatus.OFF,
                socPercent = 18f,
                gateEnabled = true,
                gateThreshold = 20,
                gateBlocked = true,
            ),
        )
    }
}

// entries 按落盘顺序（旧 → 新）给出，页面反转后最新在前；最新一条 detail 超长，
// 用来证明横向滚动能读到行末而不是尾部省略。
@Preview(name = "最近活动", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewActivity() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(
                page = AppPage.ACTIVITY,
                entries = listOf(
                    LogEntry(
                        timestamp = "2026-12-12 14:58:18.000",
                        event = "session_start",
                        detail = "sid=20261212",
                        raw = "",
                    ),
                    LogEntry(
                        timestamp = "2026-12-12 15:08:24.000",
                        event = "attempt_send",
                        detail = "idx=1, reason=补开第 1 次（callback）, gen=2",
                        raw = "",
                    ),
                    LogEntry(
                        timestamp = "2026-12-12 15:11:46.000",
                        event = "episode_start",
                        detail = "gen=3, why=callback, plan=15s / 40s / 80s / 150s / 300s",
                        raw = "",
                    ),
                    LogEntry(
                        timestamp = "2026-12-12 15:12:01.000",
                        event = "attempt_send",
                        detail = "idx=1, reason=补开第 1 次（callback）, gen=3",
                        raw = "",
                    ),
                    LogEntry(
                        timestamp = "2026-12-12 15:12:04.000",
                        event = "attempt_verify",
                        detail = "idx=1, sts=ON, ok=true, readback=3s_after_send, vehicle_accepted=true, " +
                            "trace=episode-2026-12-12-15-12-04-attempt-1-verify-ok-long-tail-for-horizontal-scroll-proof-0123456789abcdefghijklmnopqrstuvwxyz",
                        raw = "",
                    ),
                ),
            ),
        )
    }
}

@Preview(name = "最近活动（空）", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewActivityEmpty() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(page = AppPage.ACTIVITY),
        )
    }
}

@Preview(name = "使用说明", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewHelp() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(page = AppPage.HELP),
        )
    }
}

@Preview(name = "关于", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewAbout() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(page = AppPage.ABOUT),
        )
    }
}

@Preview(
    name = "深色运行中",
    widthDp = 2560,
    heightDp = 1232,
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun PreviewWatchingDarkFidelity() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(
                enabled = true,
                running = true,
                linked = true,
                status = SentryStatus.ON,
                socPercent = 62f,
                lastSuccessAt = 1_766_000_000_000L,
                successCountToday = 3,
                lastRearmLabel = "15:12",
                lastRearmSubtitle = "整车已接受",
                todayCountLabel = "3 次",
                todayCountSubtitle = "全部成功",
            ),
        )
    }
}

@Preview(name = "哨兵未知", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewWatchingUnknown() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(
                enabled = true,
                running = true,
                linked = true,
                status = SentryStatus.UNKNOWN,
                socPercent = 62f,
            ),
        )
    }
}

@Preview(name = "电量0%", widthDp = 2560, heightDp = 1232, showBackground = true)
@Composable
private fun PreviewWatchingZeroSoc() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(
                enabled = true,
                running = true,
                linked = true,
                status = SentryStatus.ON,
                socPercent = 0f,
            ),
        )
    }
}

@Preview(
    name = "字体放大运行中",
    widthDp = 2560,
    heightDp = 1232,
    showBackground = true,
    fontScale = 1.3f,
)
@Composable
private fun PreviewWatchingLargeFont() {
    SentryKeeperTheme {
        KeeperScreen(
            state = KeeperUiState(
                enabled = true,
                running = true,
                linked = true,
                status = SentryStatus.ON,
                socPercent = 62f,
                lastSuccessAt = 1_766_000_000_000L,
                successCountToday = 3,
                lastRearmLabel = "15:12",
                lastRearmSubtitle = "整车已接受",
                todayCountLabel = "3 次",
                todayCountSubtitle = "全部成功",
            ),
        )
    }
}
