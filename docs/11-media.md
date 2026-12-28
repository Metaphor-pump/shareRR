# 11 · 图片和多视频

## 原版 Share 3.9.6

沿用 [01](01-architecture.md) 的外层 APK。下列偏移均为 classes.dex 的 code_item，可用 `scripts/index.py` 生成的 `work/methods` 复查。字段和调用由反汇编确定，界面来自这台手机的深色主题。

|环节|定位和调用关系|
|---|---|
|缩略图|Gg$O00000oO.O000000o `1[3610dc]` 调 GridGalleryView 的 setMaxGridCount、setGridCount、setExtraImageCount。GridGalleryView.onMeasure 在 `1[56fb98]`。StatusImageView.setUrlIntoView `1[570f94]` 处理 URL 后调 ShareImageView.setUrlIntoView `1[570c30]`。|
|预览|GalleryActivity `1[5589a8]`、`1[558b2c]` 传入媒体集合和下标。Yl `1[47f4f8]` 打包 img_paths、img_index 和 img_status，`1[47f8b0]` 读取，`1[47f698]` 调 ViewPager.setCurrentItem。黑底、居中、页码靠底。|
|长图手势|gm$O000000o.onReady `1[65a7a0]` 对高度超过宽度两倍的图片按视口宽度缩放，中心设为原图横向中点、纵坐标零。SubsamplingScaleImageView 的触摸处理见 `1[4e88ac]`，惯性滑动见 `1[4e57a8]`。|
|清晰度|_b `1[486cfc]`、`1[4874fc]`、`1[4876dc]` 分别读取 download_image_quality、long_pic_original、save_image_original。加载、长图预览、保存各有开关。|
|缓存|ShareGlideModule `1[578fd4]` 注册 InputStream 加载器，`1[5790b4]` 从 PA 获取磁盘工厂并检查低内存设备。PA.<init> `1[453c9c]` 对 dB 传入 image 和 83886080，dB `1[64bc04]` 从 getCacheDir 建子目录并创建 ZA。PA `1[453f20]` 查询 DiskLruCache 文件，`1[453eb4]` 查大小。80 MiB 指此处的图片磁盘缓存。|
|播放|MediaPlayerActivity.onCreate `1[538bb0]` 绑定 ShareMediaPlayerView、RatioFrameLayout、播放开关、速度、触控和全屏回调。oOooO.<init> `1[77f9dc]` 创建 IjkMediaPlayer，配置缓冲和准备回调。oOooOOOo `1[78144c]` 调 IMediaPlayer.setDataSource(Context,Uri,Map)。|
|手势与横屏|ShareMediaPlayerView `1[55e3e0]` 安装 MediaPlayerTouchController，入口为 onTouchEvent `1[573164]`。`1[55d7ec]` 更新全屏状态，`1[55dbac]`、`1[55de90]` 申请方向，`1[55e360]` 处理配置变化。详情专用 MediaPlayerDetailView `1[55ae5c]` 也会设置方向。|
|播放偏好|_b `1[487014]`、`1[48749c]`、`1[487d34]` 读取 video_play_quality、video_controller_hide、video_play_list。静态类表中存在播放列表视图，不能由此推断所有入口都正确传入多段视频。|

## 0.8.15 图片长按与分享

原版 Share 的 `Yl.onLongClick`（`1[47fb14]`）读取预览当前页，调用 `oOoOo000.O000000o`（`1[76d1d8]`）显示无标题列表。`select_dialog_item_material`（`0x7f0d0235`）的最小行高为 48 dp。`oOoOOo0o`（`1[76ca44]`、`1[76cab8]`）为文字两侧各留 24 dp。

原版中「分享图片」排在保存之前。`Tl.onClick`（`1[469a40]`）的动作 3 经 `rm.O00OooO`（`2[391f98]`）和 `rm.O0000o0`（`2[3918bc]`）取得当前图片。`Cz`（`1[353b08]`）复制文件，`Ec`（`1[357598]`）列出分享目标，`Hc`（`1[367f40]`）用 `EXTRA_STREAM` 交付文件。

- [图片手势](../app/src/main/java/dev/sharerr/PhotoGestures.kt) 在图片高度超过宽度两倍时从顶部适宽显示，列表的「长图」标识仍以三倍为界。适宽时纵滑阅读、横滑翻页。双击长图放大到适宽的 1.5 倍，再次双击回到适宽。双指缩放跟随指间中心，松手后惯性滚动可点按停止。仍使用 Coil 解码整图。
- [预览页](../app/src/main/java/dev/sharerr/Gallery.kt) 和评论共用[操作列表](../app/src/main/java/dev/sharerr/ActionList.kt)。[长按菜单示例](images/gallery-menu.png)使用模拟器合成图片。列表上下各留 8 dp，整行可点。双击和双指缩放保留，缩放前后的菜单相同。
- 「分享图片」使用当前显示的清晰度。只加载了缩略图时，可先选「查看原图」或「重试原图」，加载成功后再长按分享。分享目标由 Android 系统面板列出。
- [文件导出](../app/src/main/java/dev/sharerr/PostImageExport.kt)按当前页的 URL 打开 Coil 磁盘缓存。若缓存已淘汰，尝试从同一图片地址重新加载。通过文件内容识别类型，直接复制文件到应用缓存，保留 GIF 动画。系统通过 FileProvider 给接收方临时只读权限。后续分享时清理超过 24 小时的临时文件。
- [预览测试](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt)翻到第二张，检查菜单间距和分享请求，移除原缓存后逐字节对比分享文件。[格式测试](../app/src/androidTest/java/dev/sharerr/PostImageTest.kt)用扩展名为 JPG 的两帧 GIF 验证类型和文件内容。测试拦截分享请求，未向其他应用发送图片。

## 0.3.0 多视频复现

[用户指定的微博](https://m.weibo.cn/status/5380439711941850) 在原版详情中有两处文字链接和一个 00:21 封面。点封面打开独立黑底播放器，居中暂停，右侧锁定，底部是当前时间、进度条、总时长、倍速、清晰度和全屏。切横屏后视频等比居中，两侧留黑，控制栏随方向重新布局。

同一条微博在移动站显示 00:21 和 01:02 两块视频。核对移动站 [statuses/show 响应](https://m.weibo.cn/statuses/show?id=5380439711941850)，page_info 是单个摘要，pics 中两项都有 type=video、pid、duration、url、large 和各自的 videoSrc。两个视频的媒体路径不同。不能用 page_info 覆盖每一项，也不能用封面 URL 播放。0.2.0 将 pics 全部解析为图片，只保留了 page_info 的布尔标记。

## 0.3.0 的模块与数据流

|模块|行为|
|---|---|
|[MediaData.kt](../app/src/main/java/dev/sharerr/MediaData.kt)|JSONObject.attachments 按顺序解析 pics、混排 items 及独立视频。Attachment 记录封面、原图、时长、类型和候选流。仅在唯一视频、对象 ID 一致、短链一致或流地址相同的情况下合入主卡片清晰度选项。纯图片集合不包含视频封面。|
|[MediaPanel.kt](../app/src/main/java/dev/sharerr/MediaPanel.kt)|首页、详情与引用原文共用。单视频为 16∶9 封面。多视频采用独立网格，每段显示编号和时长。混排时图片位置与播放队列位置分别计算。|
|[Gallery.kt](../app/src/main/java/dev/sharerr/Gallery.kt)|先用缩略图占位，向 Coil 请求接口提供的大图，支持 GIF、双击、双指缩放、长图适宽和平移。大图不可用时显示缩略图及重试入口。长按「保存原图」通过系统文档选择器从磁盘缓存复制服务器原文件，不重新压缩。磁盘文件已被清理时需重载。|
|[HomeModel.kt](../app/src/main/java/dev/sharerr/HomeModel.kt)|play 记录当前微博和选中的视频下标。renew 重新获取正文后匹配该视频的标识。0.2.0 的缓存没有视频条目，点击后重新取得整组。进入其他账号时清空播放器状态。|
|[PlayerScreen.kt](../app/src/main/java/dev/sharerr/PlayerScreen.kt)|Media3 ExoPlayer 通过 TextureView 输出。相同播放器处理手动切段、连续播放、进度、静音、倍速和锁定。方向变化时切换横竖布局，返回先退横屏，离开播放器释放资源并恢复系统栏。进入后台会暂停。|

### 缓存与恢复

- 图片使用 Coil，磁盘目录 cache/image，上限 80 MiB。内存上限按普通设备 23%、低内存设备 12% 配置。预览请求原图尺寸，解码仍受解码器和设备限制。这里的原图指微博返回的 large 地址。
- 另设 Media3 的 cache/video，按最近使用时间淘汰，容量 192 MiB，为 ShareRR 的选择。完整请求地址的摘要作为缓存键，地址参数改变时可能需要重新下载。媒体缓存由应用共用，切换账号不会清空。缓存不保证离线播放。
- 首页持久化媒体顺序、标识、封面和时长，省略临时视频流地址。冷启动或播放出错时重新请求当前微博。找不到匹配项会提示重试，不将第一段冒充后续视频。网络可用性、权限及源站删改会影响播放。
- 播放器每次打开默认静音，右上角喇叭只调整播放器。进度在本次播放队列内保留。支持拖动进度、横向滑动、双击播放或暂停、长按临时 2 倍速、锁定、选择可用清晰度和横屏。投屏、悬浮窗和视频下载尚未复刻。

## 0.3.0 验收记录

- 真机第一轮覆盖安装后，直接点击指定微博的 2/2，视频开始播放并显示 01:02。横屏后当前段和进度保留，切回第一段显示 00:21，拖至末尾自动进入第二段。退出横屏后第二段停在 00:26。另点一条六段微博的 6/6，时长 02:39，确认画面播放。全程未修改系统音量。
- 上述真机验证后又调整了进度条、图片预览和旧缓存兼容。最终包 versionCode 3 已覆盖安装，手机 APK 与本地构建的 SHA-256 一致。最后一次覆盖后未在手机重跑完整交互。未向用户相册写入文件。
- 本地 21 项单元测试通过，含 [MediaTest](../app/src/test/java/dev/sharerr/MediaTest.kt) 7 项。API 37 模拟器 6 项通过，含混排点击、图片翻页、长按菜单和放大。Lint 无错误，仍报告 WeiboClient 的 onRenderProcessGone 警告，代码已实现回调。

已登录时可用下面的命令在指定设备打开样本，链接由 MainActivity 解析并进入原生详情。

```sh
adb -s "$DEVICE" shell am start -W -a android.intent.action.VIEW -d https://m.weibo.cn/status/5380439711941850 -n dev.sharerr/.MainActivity
```
