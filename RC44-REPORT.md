# RC44 验收报告

## 实现

- 播放控制区左侧改用 Material Rounded 歌词图标。歌词显示时高亮，隐藏时使用 45% 不透明度，无歌词时使用 30%。
- 短按切换并保存 `SettingsStore.lyricsPreferred`。隐藏时采用对应档位的无歌词布局并隐藏状态文案。歌词加载继续运行，重新开启后恢复此前选择的滚动或海报歌词。
- 长按打开原有歌词设置，使用 Compose 的长按触感反馈。按钮提供本地化的名称、显示状态和长按操作标签。
- 保留队列优先级、页头 Tt 和设置浮层的翻译可用性判定。Ultrawide 保留常驻队列。

## 验收

- 独立执行 `:app:testFlymeGeckoUnitTest` 和 `:app:assembleFlymeGecko`，均通过。702 项单测通过，覆盖所有档位的显示状态、队列底层、状态文案和设置重新读取。
- 使用指定的凭据路径参数、`-Pflyme.uiVerification=true` 和 `-Pflyme.previewAbi=arm64-v8a` 构建。构建与模拟器运行分开进行。
- 在 `emulator-5582` 上使用合成曲目、定时歌词和封面。使用指定的 AVD 目录及 `-gpu host -feature -Vulkan` 启动。验收后恢复显示参数，并用 `adb -s emulator-5582 emu kill` 关闭。
- 实测歌词开关、队列打开与返回、切歌、进程重启恢复。车机无歌词曲目显示原提示，短按保留开关状态，长按可打开设置。关闭歌词时状态文案随歌词一起隐藏。
- 在 Android 浮动显示器中运行实际 `MiniWindowActivity`，窗口为 620×1060 像素。Flyme 系统原生小窗外框需在 Flyme 设备上验收。
- 手机竖屏、车机横屏、小窗、Short、Medium 和 Ultrawide 均验收了 Flow 和 Soak。Ultrawide 通过尺寸为 2640×960 像素，240 dpi。额外尝试 1920×700 时控制区被裁切，从 Medium 动态调整到 1920×660 时触发一次 `folioPlayerGlass` 绘制异常。

## 截图

| 场景 | 歌词开启 | 歌词关闭 |
| --- | --- | --- |
| 手机竖屏 · Flow | [开启](rc44-shots/phone-portrait-lyrics-on.png) | [关闭](rc44-shots/phone-portrait-lyrics-off.png) |
| 车机横屏 · Soak | [开启](rc44-shots/car-landscape-lyrics-on.png) | [关闭](rc44-shots/car-landscape-lyrics-off.png) |
| 小窗 · Flow | [开启](rc44-shots/mini-window-lyrics-on.png) | [关闭](rc44-shots/mini-window-lyrics-off.png) |

[手机竖屏关闭歌词后长按打开设置](rc44-shots/lyrics-settings-long-press.png)
