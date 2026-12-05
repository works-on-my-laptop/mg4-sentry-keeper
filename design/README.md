# design/

> 只放**布局**和**HTML 预览**，不写 M3 规范正文，也不定非 M3 规矩。
> 颜色 / 组件 / 字阶 / 形状默认严格遵守 Material 3。

## 文件

| 文件 | 内容 |
|---|---|
| [`LAYOUT.md`](LAYOUT.md) | 车机主界面的布局、容器色、状态矩阵、用到的 M3 组件（**唯一正文**） |
| [`preview/index.html`](preview/index.html) | 主界面预览：顶部「场景」下拉（11 个状态 + 关于弹窗）、明暗切换、「窗口」尺寸下拉（1706×880 / 1280×720 / 1024×600）；布局始终两列；应用内控件只做静态展示，例外是闸门卡的开关与阈值滑杆（可交互，用于评审拦截 / 放行）。`?clean=1` 隐藏控制条（视口同尺寸即 1:1 截图），`?scene=`、`?theme=`、`?w=&h=` 直达 |
| `screenshots/` | 本地截图（**已 ignore，不入库**） |

## 工作流

1. **严格 M3**：只用 Material 3 的组件、color role、type scale、shape；不自造 token / 颜色 / 组件。
2. **HTML 预览先行**：先改 `preview/index.html`；审核通过前不改 Compose。
3. **落地**：实现 → 截图 → 同步 `LAYOUT.md` 与预览 → 提交。
