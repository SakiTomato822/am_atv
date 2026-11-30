# RC43 验收报告

Apple Music 的 TTML 解析器在给每行选择译文时，分别比较正文和背景人声。比较前调用 `ChineseText.simplified`，转为小写，再移除 Unicode 空白、标点和符号。与原文相同的候选译文会被跳过，已有的候选顺序继续生效。没有不同的候选时，对应字段为 `null`。

英语、日语、闽南语和粤语的样例在措辞不同时保留译文。全部重复的歌曲经过现有的可用性判断后，已开启的翻译选项显示为不可用。

## 验收结果

| 检查 | 结果 |
| --- | --- |
| `:app:testFlymeGeckoUnitTest` | 699 项通过，0 项失败，0 项跳过。RC43 的 5 项测试覆盖正文、背景人声、内联与本地化译文，以及翻译选项不可用的状态。 |
| `:app:assembleFlymeGecko` | 单独运行并通过。`app-flymeGecko.apk` 仅包含 `arm64-v8a` 原生库。 |

两项任务均使用指定的开发者 token 文件路径作为 Gradle 参数，并启用 `flyme.uiVerification=true` 和 `flyme.previewAbi=arm64-v8a`。首次运行时 Kotlin daemon 无法写入其缓存目录，Gradle 自动改用进程内编译。最终两项验收均显式指定 `kotlin.compiler.execution.strategy=in-process`。

验收期间没有运行模拟器。新增测试使用虚构文本，JVM 测试使用样例字符映射代替 Android ICU，应用运行时使用 Android ICU。
