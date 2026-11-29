# RC40 验收报告

## 实现

欢迎页开场采用 HTML 原型 A 的三色流动渐变和纯白等宽手写。现有笔迹按 2.3 倍速播放，完整笔画路径只构建一次。播放中只有当前笔画的路径前缀随时间增长。笔尖跟随原始采样时间插值。

| 时间点 | 从开场计时 |
| --- | ---: |
| 30% 书写 | 0.952 s |
| 书写完成 | 3.174 s |
| 停顿结束，开始缩放移动 | 3.454 s |
| 欢迎页开始淡入 | 3.747 s |
| 缩放移动中点 | 3.779 s |
| 欢迎页完全显示 | 4.647 s |

横屏和手机竖屏分别使用当前布局中主标题的实际位置与尺寸作为变形终点。手写完全淡出后，主标题和按钮沿用欢迎页原有的错峰入场。点击屏幕任意位置可直接进入完成态。性能模式、减少动态效果和系统关闭动画仍可绕过开场。亚克力、磨砂、封面加载等待和走马灯暂停已移除。

## 构建与验收

- `:app:testFlymeGeckoUnitTest` 通过，693 项测试，0 失败，0 跳过。笔迹测试覆盖 2.3 倍速、笔画间隔、笔尖插值、变形与淡入的时间，以及跳过后的完成态。
- `:app:assembleFlymeGecko` 在另一次 Gradle 调用中通过。两次构建都使用任务指定的 Gradle 参数，Kotlin 编译采用进程内模式。APK 的原生库只有 `arm64-v8a`，并以该 ABI 安装到 `emulator-5582`。
- 构建时模拟器处于关闭状态。设备验收使用从现有配置创建的独立 Android 15 AVD，内存 4 GB，横屏 1920 × 1080，启用宿主 GPU 并关闭 Vulkan。浅色和深色分别通过系统外观切换。录制前先在应用中加载 Browse 封面，再从 Settings 的 **View welcome guide** 回放。
- 在书写期间点按屏幕中央，下一次页面更新直接显示完整欢迎页。独立回放分别验证了系统动画比例为 0 和 Low Spec Mode 开启时直接进入欢迎页。[点击跳过](rc40-shots/skip-end.png) · [关闭系统动画](rc40-shots/disabled-end.png) · [Low Spec Mode](rc40-shots/low-end.png)

## 录屏与截图

录像由 `adb -s emulator-5582 shell screenrecord` 录制。截图取自录像，以笔画进度和缩放位置核对最接近目标的实际帧。两种外观在书写阶段均显示相同的渐变和白色笔迹，封面墙从后续淡入开始可见。模拟器录屏采样不均匀，截图与目标时刻有少量偏差。

| 外观 | 录屏 | 约 30% 书写 | 100% 书写 | 变形中段 | 完成态 |
| --- | --- | --- | --- | --- | --- |
| 深色 | [MP4](rc40-shots/intro-dark.mp4) | [PNG](rc40-shots/dark-30.png) | [PNG](rc40-shots/dark-100.png) | [PNG](rc40-shots/dark-mid-morph.png) | [PNG](rc40-shots/dark-end.png) |
| 浅色 | [MP4](rc40-shots/intro-light.mp4) | [PNG](rc40-shots/light-30.png) | [PNG](rc40-shots/light-100.png) | [PNG](rc40-shots/light-mid-morph.png) | [PNG](rc40-shots/light-end.png) |

同一模拟器旋转至竖屏后也完成了回放，笔迹向下移动并淡出，再由竖屏布局底部的主标题接续。[竖屏变形](rc40-shots/portrait-mid-morph.png) · [竖屏完成态](rc40-shots/portrait-end.png)

## 与 HTML 原型 A 的对照

![左侧为 RC40，右侧为原型 A-3000.png 的舞台区域](rc40-shots/compare-writing.png)

用笔尖在第一个小写 o 上的位置对齐两张图。原型文件名 `A-3000.png` 对应的可见笔画仍在第一个 o，按原始笔迹时间约为开场后的 1.8 秒。RC40 按同一书写进度取帧，笔尖比参考图多走了一小段。对照图把两侧舞台缩放到同样大小。原型保留网页内圆角舞台，RC40 的渐变铺满应用窗口，模拟器录像保留系统栏，视频压缩也使渐变色阶略有差异。[RC40 原始取帧](rc40-shots/dark-prototype-phase.png) · [原型原图](rc40-shots/prototype-A-3000.png)

完成态沿用应用自身的欢迎页。封面墙使用 Browse 专辑封面，配有应用现有的遮罩、丝带、导航、按钮和本地化文案。HTML 原型用倾斜色块和固定的中文网页布局演示这些元素。RC40 的淡入以整个欢迎页为一层，主标题在手写淡出后才开始原有的入场，因此不会与手写重叠。

## 帧时间

在设置页回放前执行 `dumpsys gfxinfo dev.amatv.flyme.preview reset`，点击回放后约 5.5 秒读取 `dumpsys gfxinfo dev.amatv.flyme.preview framestats`。两次采样均关闭录屏，数据包括回放入口和完成态的少量帧。

| 外观 | 渲染帧数 | Android 判定卡顿 | 旧口径卡顿 | p50 | p90 | p95 | p99 | GPU p95 | 错过帧截止时间 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| [深色](rc40-shots/gfxinfo-dark.txt) | 308 | 7（2.27%） | 267（86.69%） | 28 ms | 34 ms | 36 ms | 48 ms | 23 ms | 7 |
| [浅色](rc40-shots/gfxinfo-light.txt) | 310 | 8（2.58%） | 269（86.77%） | 27 ms | 34 ms | 42 ms | 61 ms | 22 ms | 8 |

两次采样的 Missed Vsync 均为 0。帧时间来自通过 ARM 转译运行可调试预览 APK 的模拟器，旧口径显示多数帧超过其预算。
