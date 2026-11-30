# RC41 验收报告

## 语音播放个人电台

- 声明 `Open_Net_Radio`（`0x0A000001`）、`Play_Net_Radio`（`0x0A000004`）和 `Play_Net_Radio_Query_By_Favourite`（`0x0A000040`）。复核 MediaCenter 的 `getMediaSubFeature` 和 `packSemantic` 后确认，三个编码共用的回调会转发 `channelName`、`titleName`、`typeName` 和 `subTypeName`。频道查询（`0x0A000080`）和分类查询（`0x0A000020`）另有各自的编码。三个已声明语义只在上述名称和类型槽均为空时播放个人电台。
- 通过当前账号请求 `GET /v1/catalog/{storefront}/stations?filter[identity]=personal`。返回电台时使用现有的电台播放路径并播报「正在播放 <电台名>」。没有电台时使用现有的「没找到 个人电台」反馈。
- `parseSemantic` 每次返回 `Ignored` 时记录一条日志，内容为语义码和原始 JSON 槽位键名。协议测试核对了声明、三个普通请求以及带频道名或类型名的请求。

## 语音单曲续播

- 使用与语音搜索相同的 Apple Music 响应解析器，将真实结构的 `results.library-songs.data` JSON 送入单曲 `SongList` 队列，并调用自然结束入口 `advanceNext(manual = false)`。修复前，有 `playParams.catalogId` 的样例已经会将目录 ID 交给推荐电台并续播。没有该字段的样例仍解析为 `CatalogKind.Song`，但 `catalogId` 落到用于原曲播放的 `i.voiceSong`，旧队列把它当成推荐种子。修复前两个测试跑出一通过、一失败，失败项为 `libraryOnlyVoiceSongEndsWithoutRequestingOrWaitingForAutoplay`。语音等待播放确认的逻辑只观察队列和播放状态。
- 修复后，`libraryVoiceSongWithCatalogIdContinuesWhenItEnds` 验证自然结束后进入 `Autoplay` 条目。只有资料库 ID 时，队列记录原因，曲终无需等待推荐。`libraryOnlyVoiceSongSeedsAutoplayAfterCatalogRelinking` 验证播放过程中获得目录 ID 后仍可开始加载推荐。续播继续遵循用户的循环模式和 Autoplay 开关。

## 构建验收

- `:app:testFlymeGeckoUnitTest` 通过，697 项测试，0 失败，0 跳过。
- `:app:assembleFlymeGecko` 在单独一次 Gradle 调用中通过。两次构建均在模拟器关闭时运行，使用任务指定的开发者 token 文件路径、`flyme.uiVerification=true` 和 `flyme.previewAbi=arm64-v8a`。
- 在 `emulator-5582`（Android 15）安装并冷启动 APK，确认应用 ABI 为 `arm64-v8a`。搜索 `Love Options` 返回歌曲，点击单曲进入 Apple Music 登录页。模拟器上的账号处于登出状态，因此无法验证实际曲终续播或个人电台播放。检查结束后关闭了该模拟器。

## 待实车验证

- 需在车机上确认「播放我的电台」实际识别出的语义和槽位、AM Folio 是否赢得 MediaCenter 路由、登录账号能否开始播放及 TTS 播报。即使声明成功，系统仍可能优先选择默认网络电台 App。
- 本次无实车日志。实车语音点播后的自然续播仍需核对，包括资料库命中时实际返回的 Apple Music ID。
