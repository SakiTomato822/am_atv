# RC42 验收报告

## 实现

- 全屏手机竖屏的无歌词页使用距两侧 26dp 的方形封面，保留阴影与下拉关闭手势。高度不足时缩小封面并保持居中。标题和副标题左对齐，右侧是两个 36dp 的玻璃按钮。
- 无歌词页底部直接显示原有进度条、70dp 播放键、上一首、下一首、译和队列。Tt 与收起箭头使用同一基色，Tt 和译均以 30% 不透明度显示，并保留点击。
- 等待歌词时使用同一布局并显示加载文案。暂时失败时显示原失败文案及重试入口。确认无歌词后省去状态行。
- 滚动歌词和海报沿用原有布局。队列打开时沿用原弹层及控制卡，小窗继续使用原布局和歌词等待策略。

## 验收

- `:app:testFlymeGeckoUnitTest` 通过，698 项测试，0 失败、0 错误、0 跳过。
- `:app:assembleFlymeGecko` 单独运行通过。两次 Gradle 调用均使用任务指定的开发者凭据文件参数、`flyme.uiVerification=true` 和 `flyme.previewAbi=arm64-v8a`，并在模拟器关闭时执行。
- 仅使用 `emulator-5582`，按指定的 AVD 路径及 `-gpu host -feature -Vulkan` 启动。正式预览 APK 安装并冷启动成功，ABI 为 `arm64-v8a`。
- 临时本地样例 Activity 驱动实际播放器组件及其显示状态解析。样例固定播放进度与歌词结果，封面显示 Android 原有的回退图。样例代码未进入提交。此次视觉验收使用本地回调，Apple Music 登录、串流和资料库服务写入留待实际账户环境验证。
- 样例中点击加库、收藏和播放后，图标切换为对勾、实心星和暂停。拖动进度条后时间从 0:20 更新为 1:18。译按钮触发设置回调。队列可以打开和收起，两首样例可以往返切换。切回无歌词页时显示新布局，封面下拉可关闭播放器。
- 另外检查了模拟的小窗宿主、暂时失败及 1080×1600 的矮窗口。小窗显示原有封面、状态行与控制卡。暂时失败显示原文案及重试按钮。矮窗口的封面居中缩小，且保持正方形。
- 验收后复原 `wm size`、密度与旋转设置，装回正式预览 APK，再通过 `adb -s emulator-5582 emu kill` 关闭模拟器。

## 截图

手机截图为 1080×2400，车机横屏截图为 1920×1080。滚动歌词、海报和车机横屏用于检查原有布局。

| 场景 | 截图 |
| --- | --- |
| Flow 深色 | [01-flow-dark.png](rc42-shots/01-flow-dark.png) |
| Soak 深色 | [02-soak-dark.png](rc42-shots/02-soak-dark.png) |
| Flow 浅色 | [03-flow-light.png](rc42-shots/03-flow-light.png) |
| 歌词加载中 | [04-lyrics-loading.png](rc42-shots/04-lyrics-loading.png) |
| 滚动歌词 | [05-scrolling-lyrics.png](rc42-shots/05-scrolling-lyrics.png) |
| 海报 | [06-poster.png](rc42-shots/06-poster.png) |
| 车机横屏无歌词 | [07-car-landscape.png](rc42-shots/07-car-landscape.png) |

## 与 H5 Flow 参考图对照

左侧是 Android，右侧截取自 `rc42-ref/flow-none.png` 的手机区域。两边按相同宽度并排，保留各自纵横比。

![RC42 与 H5 的 Flow 无歌词页并排对照](rc42-shots/flow-comparison.png)

- Android 使用多色几何封面回退图及原生 Flow 取色背景。H5 使用蓝色带橙色高光的示例封面，背景偏蓝。
- Android 保留系统状态栏、下拉把手和导航手势条。H5 参考中的手机区域约为 390×840。等宽并排时，Android 的封面起点和底部控件位置略低。
- Android 使用原有的进度条及时间排版，可见圆形滑块。H5 的进度线较粗。Android 的上一首、下一首更靠近播放键，底部两端的图标也略靠内。
- Android 使用原生字体、图标和圆形玻璃按钮。收藏和加库图标较小，玻璃边缘高光更明显。

## RC42-FIX

- 换歌等待歌词时，所有播放器尺寸都按偏好继续显示海报或滚动歌词。无歌词页只在歌词状态为 `Unavailable` 时出现。回归测试覆盖全尺寸 `Pending`、队列及小窗布局。
- 保留全尺寸竖屏的歌词曲目身份校验。电台等无需查询歌词的曲目可能沿用上一首的歌词状态，校验可避免无歌词页显示上一首的加载或失败状态。当前曲目的加载文案、失败文案和重试按钮沿用原有逻辑。
- 模拟器关闭期间，使用指定凭据文件参数、`flyme.uiVerification=true` 和 `flyme.previewAbi=arm64-v8a` 分别运行了 `:app:testFlymeGeckoUnitTest` 和 `:app:assembleFlymeGecko`。698 项单测全部通过，APK 构建通过。此次无需启动模拟器或补拍截图。
