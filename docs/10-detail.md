# 10 · Share 微博详情与图片预览

本文记录 0.2.0 的详情页。视频播放、缓存和图片操作见 [0.3.0 图片和多视频](11-media.md)。

## 0.6.6 评论单击菜单

原版 Share 在 `classes.dex` 的 `hh.O000000o 6607fc` 中区分头像、赞、内嵌回复和评论行。评论行在偏移 00df 至 0171 组装无标题列表并显示对话框。`hh.onClick 661494` 按选中的动作分发。普通评论的顺序如下。

|选项|原版依据|ShareRR 行为|
|---|---|---|
|回复|7f1203ab，`eh.onClick 6519e8`|选择后打开编辑框，目标为点中的评论 ID 或楼中楼回复 ID。|
|转发|7f1203dd，`oo0O00Oo 79c6e4`、`jz 66dcb8`|打开原微博的转发草稿，预填 `@昵称:评论`。楼中楼的回复再追加 `//@根评作者:根评`，点根评本身时不会重复。|
|复制|7f1203ad，`Lf 378a08`、数组 7f030018、`Cv.onClick 34f520`|显示「复制内容」「自由复制」「复制 @昵称」。自由复制进入可选中文字的页面，昵称项按原版复制昵称本身。|
|投诉|7f1203dc，`UB.O0000Oo 46c550`|通过 HTTPS 打开微博官方投诉表单，传入评论 ID 和类型 2，交由用户处理。|

原版还会根据作者身份、翻译偏好和屏蔽状态增加选项。自己的评论、自己微博下的评论和自己根评下的回复可见「删除」，ShareRR 提示后进入微博网页核对，删除由网页完成。原版翻译开关默认关闭，ShareRR 尚未提供翻译。被本地规则过滤的行不会进入列表。

[DetailScreen](../app/src/main/java/dev/sharerr/DetailScreen.kt) 将一级评论、楼中楼根评和单条回复的单击交给 [CommentMenu](../app/src/main/java/dev/sharerr/CommentMenu.kt)。长按仍可打开原有的快捷菜单，点击内嵌回复预览仍进入楼中楼。底部的「说点什么吧」和楼中楼右上角的「回复评论」仍直接进入编辑框。

0.6.6 通过 43 项单元测试和 25 项 API 37 模拟器测试。新增的 [两个评论用例](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 核对菜单顺序和行距、回复对象、转发草稿、复制选项和删除提示。投诉仅检查构造的地址，没有访问或提交表单。真机只覆盖安装并核对版本与文件校验值。

## 0.6.5 正文沿原路收回

- [CardMotion](../app/src/main/java/dev/sharerr/CardMotion.kt) 用一个进度控制卡片边界、圆角、内容位置和缩放。进度 0 对应被点击的卡片，进度 1 对应全屏正文。进入和返回使用相同的绘制逻辑。收回时，来源页从裁剪框四周露出，整个正文窗口保持不透明。
- [TimelineCard](../app/src/main/java/dev/sharerr/FeedScreen.kt) 通过微博 ID 匹配来源卡片。点击引用区时还会匹配引用微博 ID，避免同一篇原文被多条微博引用时选错位置。正文完全展开后释放过渡图层，返回开始时重新读取来源卡片的边界和图像。如果只露出半张卡片，裁剪框只收至可见部分。
- [DetailScreen](../app/src/main/java/dev/sharerr/DetailScreen.kt) 收到顶栏或系统返回时，完整收回用时 360 毫秒。页面内右滑按水平位移占页面宽度的比例直接更新进度，手指停下时进度保持，反向拖动可重新展开。松手时沿当前位置完成或回弹。支持预测性返回的系统还可以通过边缘手势控制同一条路径。楼中楼及没有来源卡片的链接仍使用水平滑出。
- [DetailDeviceTest](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 对比展开和收回到相同位置的像素，覆盖底层卡片重建、移动及内容更新。实际触摸测试在拖动中暂停、反向、松手，逐次检查正文下沿与手指位移的对应关系。另用系统返回事件检查中途取消。
- 0.6.5 通过 43 项单元测试和 23 项模拟器测试。手机覆盖安装后仅核对版本和安装包校验值。

## 0.6.4 从卡片展开正文

- 时间线、个人主页和搜索结果共用 [TimelineCard](../app/src/main/java/dev/sharerr/FeedScreen.kt)。点击时读取卡片在窗口内的原始边界和可见范围。点引用微博时读取引用区域，点转发、评论或赞的计数时读取所在卡片。
- [CardMotion](../app/src/main/java/dev/sharerr/CardMotion.kt) 在进入正文时临时记录被点击卡片的绘图层。展开从可见区域开始，卡片内容以完整边界定位，已加载的缩略图随卡片一起移动。400 毫秒内裁剪框扩展到全屏，正文接替卡片，结束时释放临时图层。导航栈只保留坐标和标识。没有卡片位置的入口用 330 毫秒侧滑进入。
- 0.6.4 的系统返回和顶栏返回都用 250 毫秒右移退出。0.6.5 已将有来源卡片的正文改为沿原路收回。
- [DetailDeviceTest](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 在固定的动画进度下采样像素，检查初始卡片、向外扩展的内容、整页正文以及滑出一半时的前后两层颜色。另一个用例把第 11 条微博的作者栏滚到顶栏后方，检查起始裁剪位置，返回后核对正文的屏幕坐标。
- 0.6.4 通过全部 43 项单元测试和 23 项 API 37 模拟器测试。Lint 无错误，保留一条原有的 WebKit 回调警告。
- 0.6.4 真机从同一张时间线卡片两次进入正文，分别通过顶栏返回和右滑退出。两次返回后原卡片的左、上、右、下边界均为 36、348、1164、1478 px。动画中间帧的颜色检查在模拟器完成。

## 微博地点标签

在同一条带四张图片的微博中，原版 Share 把地点放在配图下方。真机密度为 3，标签高 72 px，图标区域为 54 × 54 px，文字按「地点 · 城市」排列。点击进入 `CardListActivity`，其中有地图、地址和此地微博。ShareRR 0.8.36 会把地名同时显示为正文链接和网页卡片。

- 原版从 `annotations` 读取 `place`，见 2[1c8068]、2[1c80a0]。地点对象的 `poiid`、`title` 见 2[3506b8]、2[3506c2]。地点页以 `100101` 为前缀，见 2[1ced60] 和 1[45d5ea]。
- [地点解析](../app/src/main/java/dev/sharerr/PostPlace.kt) 读取微博提供的地点信息，也识别旧缓存里指向地点的网页卡片。发布 IP 属地和作者的个人资料不参与判断。正文只隐藏末尾与标签对应的链接，纯文本、正文中间的链接及其他地点链接保留。
- [地点标签](../app/src/main/java/dev/sharerr/PlaceTag.kt) 用于时间线、微博正文及转发引用。点标签后才加载此地微博。可打开微博地点页或在系统地图中按城市和名称查询。只有链接时打开对应微博网页，只有名称时尝试使用地图应用。查看帖子不会申请定位权限。
- [单元测试](../app/src/test/java/dev/sharerr/PostPlaceTest.kt) 覆盖解析、旧缓存和分页。[模拟器测试](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 用本地样本验证显示、去重、跳转和返回。

## 0.8.7 引用区宽度

[时间线](../app/src/main/java/dev/sharerr/FeedScreen.kt)与[微博正文](../app/src/main/java/dev/sharerr/DetailScreen.kt)共用 `QuoteBlock`。引用背景、点击区域和展开动画都占满所在卡片的宽度。文字和配图沿用正文页的水平 16 dp、垂直 7 dp 内边距。时间线卡片的外边距、主帖左侧缩进、摘要行数和图片质量设置保持原样。

[布局测试](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt)在卡片模式、无卡片且主帖缩进、微博正文三种情况下测量引用内容的左边界，从边缘点击打开原帖，核对转场的左右边界及返回后的文字位置。

## 0.8.6 话题和徽章

对照[同一条公开微博](https://m.weibo.cn/status/5380773989322039)时，原版 Share 的 `StatusDetailActivity` 在两张图片下方显示 24 dp 高的圆角话题入口。点击后进入 `SearchActivity`，输入框保留两端的 #，默认选中「综合」。旧版 ShareRR 将 `page_info.type=search_topic` 当成普通网页，显示封面和「0讨论 0阅读」。

下图为 API 37 模拟器的测试数据。日间样本故意加长最后一名评论者的昵称，用于检查省略号、徽章和点赞按钮之间的间距。

|日间|夜间|
|---|---|
|<img src="images/topic-badges-day.png" width="300" alt="日间话题入口、金 V、皇冠和两种等级粉丝牌">|<img src="images/topic-badges-night.png" width="300" alt="夜间话题入口、金 V、皇冠和两种等级粉丝牌">|

- [TopicTag](../app/src/main/java/dev/sharerr/TopicTag.kt) 识别话题卡、匹配的 `tag_struct` 和旧版移动站搜索卡缓存。话题名不带两端的 #，点击时恢复完整话题。正文里的普通话题走同一入口。独立的超话与订阅页保留原有路径。
- [DetailModel](../app/src/main/java/dev/sharerr/DetailModel.kt) 先显示标题。缺少统计时，仅在详情页尝试读取同名话题页的统计，最多等待 3.5 秒。无法核实的讨论数、阅读量和其他话题的数据不会显示。原版对照时的「2441新讨论」是动态值，移动站未必返回相同口径。
- [Identity](../app/src/main/java/dev/sharerr/Identity.kt) 按 `verified_type` 和 `verified_type_ext` 区分个人认证、金 V 和机构等认证。对照帖作者的 `mbtype=12`、`svip=1`、`mbrank=4` 对应黑金皇冠 IV。原版 3 倍密度屏幕上的金 V 为 42 × 42 px，独立皇冠约 116 × 42 px。皇冠和热搜标记依照真机画面绘制。会员失效时即使仍有历史等级也不展示。
- [徽章渲染](../app/src/main/java/dev/sharerr/IdentityBadges.kt) 读取评论自己的 `comment_badge`。其中 `loyal_fans` 的 `type_and_level` 分别给出类别和等级。微博返回的[钻粉 1](https://h5.sinaimg.cn/upload/114/962/2022/07/08/member_0_bigfan3_1.png)和[金粉 3](https://h5.sinaimg.cn/upload/114/962/2022/07/08/member_0_bigfan2_3.png)均为 101 × 42 px。标准等级随包提供，组合图使用接口的 `pic_url`，避免重复显示会员皇冠。粉丝等级按评论解析，不写入用户全局资料。

### 原版定位

| 对象 | 本地 Share.apk 的证据 |
|---|---|
| 微博与话题 | `EL.O000000o` 2[1c7954] 分别读取 `topic_struct`、`page_info`、`tag_struct` |
| 用户认证和会员 | `mL.O00000Oo` 2[347a1c] 读取 `verified_type`、`verified_type_ext`、`mbtype`、`mbrank`、`icons` |
| 图标 | `xQ.O000000o` 2[3df45c]、`oo00o0o.O00000Oo` 1[797cd8] 对应认证图标选择。金 V 为 `0x7f08005f`，文件 `km.webp`。[提取脚本](../scripts/badge_assets.py) 直接复制本地 APK 的认证图、博主和旧版金粉、铁粉标记 |
| 评论 | `hL.O000000o` 2[323480] 读取评论用户、回复与 `comment_infos`。新版带等级的徽章由移动站评论响应提供，和 APK 中没有等级的旧图分开处理 |

### 验证记录

0.8.6（20）通过 86 项单元测试。API 37 模拟器通过 5 项回归测试，覆盖话题与徽章、图片链接、搜索筛选、个人主页设置、正文滑动返回。换用原像素图标资源后，在最终包上再次运行话题与徽章专项，确认两种主题、长昵称、隐藏图标、连续话题的第二个链接和两种返回操作。Lint 无错误，仍有原有 WebKit 回调警告。真机只对照了更新前的两个页面，更新后核对版本和安装包校验值，未启动新版。真实话题页是否提供新讨论数仍取决于微博的响应。

## 0.8.5 正文图片链接与长图二维码

[ReadingText](../app/src/main/java/dev/sharerr/ReadingText.kt) 统一处理时间线、正文、引用和评论的链接样式。「查看图片」、话题和昵称使用主题链接色，正常、聚焦、悬停和按下时均无下划线。

移动站会用 `weibo.cn/sinaurl?u=…` 包装图片地址。解析器对唯一的 `u` 参数解码一次，检查地址、图床域名和图片路径，兼容直接指向微博图床的链接。普通网页保留原有路由。同一段文字里的图片按链接位置排序，点击时读取各链接当前屏幕坐标，传给 [Gallery](../app/src/main/java/dev/sharerr/Gallery.kt)。相同的「查看图片」文字可以打开不同原图，翻页后会向相应链接收回。

[PostImage](../app/src/main/java/dev/sharerr/PostImage.kt) 在最终尺寸上使用 ZXing 本地绘制二维码。二维码内容和页脚文字共用当前微博的 `https://m.weibo.cn/status/{id}` 地址。浅色、深色均使用黑码白底并留四个模块的白边。预览、相册和分享共用同一张位图。[扫一扫](../app/src/main/java/dev/sharerr/Scanner.kt) 从相册识别超长图片时，如果缩略图无法解码，会按原始像素重读右下角，最多 512 × 512 像素。

0.8.5（19）通过 82 项单元测试和 6 项 API 37 模拟器测试。[DetailDeviceTest](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 使用两处同名图片链接、话题和昵称，检查截图中的链接色和下划线，逐一点击第二张、第一张，确认页码、转场位置和返回后的正文位置。另测图文混排、选择评论和预览切换。[PostImageTest](../app/src/androidTest/java/dev/sharerr/PostImageTest.kt) 解码深浅色位图、带评论的 PNG 和自动缩放的 200 行长图，核对打开的是当前微博。手机仅覆盖安装并核对包版本及校验值，未启动新版或在手机上导出图片。

## 0.8.4 长图深色模式

[生成选项和预览](../app/src/main/java/dev/sharerr/PostImageDialog.kt) 都可切换深浅色。纯文字微博也能选择。首次默认浅色，之后由 `POSTER_DARK` 记住上次选择，和阅读主题、原图偏好相互独立。

[长图绘制](../app/src/main/java/dev/sharerr/PostImage.kt) 为正文、引用、评论、链接、分隔线和页脚分别指定颜色，照片、头像和视频封面保留原色。预览页用同一份正文、评论和原图设置重新绘制，期间保留已有预览并暂停导出。成功后替换图片，失败时保留原图。保存到相册和系统分享使用当前位图。

0.8.4（18）通过 81 项单元测试与 3 项长图模拟器测试。[PostImageTest](../app/src/androidTest/java/dev/sharerr/PostImageTest.kt) 检查深浅色布局、文字与引用配色、媒体原色，并读取相册和分享 URI 中的 PNG，与预览位图逐像素比较。[DetailDeviceTest](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 验证纯文字微博、选择评论、切换配色、记忆选择和返回。测试没有向外发送图片。

## 0.6.3 返回与生成长图

- [ShareApp](../app/src/main/java/dev/sharerr/MainActivity.kt) 将来源页保留在正文下方。[DetailScreen](../app/src/main/java/dev/sharerr/DetailScreen.kt) 在正文上方显示楼中楼。0.6.3 的右移淡出已在 0.6.4 改为纯右移。退场完成后才关闭相应页面，期间重复返回不会多退一层。
- 本地原版 APK 的 `Lf.O000000o` 1[37a16c] 使用 0x7f1202b9 至 0x7f1202bb 的评论和原图选项。`Sv.onCheckedChanged` 1[466430] 保存原图偏好，`Uv.onClick` 1[472620] 分发到选择评论或直接生成。`ooOooo0O.O000000o` 1[7cdbf4] 组装图文并输出位图，`_b.O000OoO0` 1[486db0] 指向 longpicshare。
- [PostImageDialog](../app/src/main/java/dev/sharerr/PostImageDialog.kt) 在正文完整加载后提供两种模式。评论选择复用评论接口、分页与本地过滤，不改变当前标签。勾选原图会优先获取高清资源，失败则回退到缩略图。视频显示封面和播放标记。
- [PostImage](../app/src/main/java/dev/sharerr/PostImage.kt) 在后台按 1080 px 宽度测量完整正文、引用、媒体和所选评论。过长时等比缩小，超过内存与尺寸限制时明确提示。导出用浅色背景，底部保留微博链接。预览不会自动保存。
- [PostImageExport](../app/src/main/java/dev/sharerr/PostImageExport.kt) 在 Android 10 及以上通过 MediaStore 保存到 Pictures/ShareRR，Android 9 由系统文档选择器指定位置。系统分享只授予所选文件的临时读取权限。再次分享时清理超过 24 小时的分享缓存。
- [DetailDeviceTest](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 验证短滑回弹、长滑退出、系统返回、顶栏返回、楼中楼连续返回、选择评论和重新生成。[PostImageTest](../app/src/androidTest/java/dev/sharerr/PostImageTest.kt) 用 38 行正文、转发卡片、视频封面和图片评论生成 PNG，读回相册图片与分享 URI，核对尺寸及末尾原图像素。
- 0.6.3 真机通过公开的多视频微博进入「更多 → 生成长图 → 不包括评论」。预览图区域为 1128 × 1324 px，无缺图提示，可逐层返回正文、时间线。相册读写和分享 URI 只在模拟器验证，未实际发送图片。Android 9 文档选择器未实机测试。

分析样本沿用 [01](01-architecture.md) 的外层 APK。手机窗口确认本次点击时间线进入 `StatusDetailActivity`。`StatusDetail2Activity` 也存在，下面按真机启用的前者复刻。地址为 classes.dex 的十六进制 code_item 偏移。

## 原版调用与参数

|行为|证据与职责|
|---|---|
|入口与正文|`StatusDetailActivity.O000000o 552bf4` 经 O000oo0O 选择目标类，Bundle 携带 status、anchorComment、isRetweet、index。`O00000o 553858` 另解析 sinaweibo 链接的 mblogid、seccomment。另一版在 `5519ac` 读取对应参数。|
|更新内容|`onCreate 5542b0` 创建 Si。`553fd0` 调 Si.O000000o(String,Z)，`554190` 调 Si.O00000Oo(String)。`4618d4` 构建 id、isGetLongText，`46191c`、`4619f0` 创建 Ni 与 Pi。Ni.apply `3847c8` 和 Pi.apply `45677c` 分别调用 jA 的 statuses/show、statuses/extend。|
|评论|Bh.O0000o0 `34b0c0` 读取正文、根评、锚点等。`34b1ec` 读取 sortByTime，创建 Kh。Bh `34ae2c`、`34afc0` 等调用 Kh.O000000o(Ch,int,String)。`3732dc` 有 oo0OOOO0 和 ooo000o0 两条分支，分别到 `79fbf4` comments/show 和 `7d0610` comments/build_comments。另一路 `79fed8` 到 comments/hot_timeline。|
|排序与翻页|Bh `34a6c8`、Ch `34e598` 含 flow=0/1。ooo00000 `7cf2b0` 构造 count、fetch_level、anchor_id、max_id、max_id_type、since_id 等字段。不能将旧包的所有字段照搬到移动站。|
|转发|oj.O000000o `7885e8` 组装 id、page、count、pagesize、sourcetype，`788708` 构造 mj，mj.apply `67b4e4` 调 jA.O00000o(Map) 即 statuses/repost_timeline。|
|楼中楼|Dj `354f48` 和 hh `6607fc` 有楼层入口。StatusCommentFloorActivity `550898` 进入 `5508bc`，可传 sortByTime、commentHeader、backStateMode。`550aa4` 读取 status、statusComment、anchorComment、isSelectMode，onCreate `550b64` 创建 Bh。根评与选中回复是两个独立对象。|
|图片|Ig `36a134`、Mg `3810f4`、Pv `457948` 调 GalleryActivity。`5589a8` 把缩略图容器、集合、下标与微博传到 `558b2c`。Yl `47f4f8` 打包 img_paths、img_index、img_status，`47f8b0` 读列表和选中位置。|

## 真机观察

1200 × 2608，密度 3，深色主题。正文页保留固定的「微博正文」工具栏，左侧返回，右侧分享、更多。正文为通栏深灰色，左右约 16 dp，头像约 36 dp。引用原文底色更暗，计数在配图上方，双图各占内容区约三分之一。点正文中的 @名字 可进入作者页。

标签次序为转发、评论、赞，评论默认选中。滚动后 48 dp 的标签条停在工具栏下，切转发时保持吸顶。评论区上方显示「按热度」。列表有头像、来源、心形计数、缩进正文、深色折叠回复和缩进分隔线。底栏为「说点什么吧……」、心形和转发。点击内嵌回复进入「共 N 条回复」，标题右侧是「回复评论」，根评下能查看原微博，观察到默认按时间及选中回复高亮。图片预览是黑底居中，底部有当前位置和总张数。

## 与新客户端的边界

原包路径见 [接口索引](05-api.md)。新客户端沿用 [09](09-android.md) 中已登录的移动站会话，参考微博[详情页面公开脚本](https://h5.sinaimg.cn/m/weibo-lite/js/statusLite.573aed89.js)及[编辑页公开脚本](https://h5.sinaimg.cn/m/weibo-lite/js/composer.b7cc9913.js)核对请求和字段。移动站的接口和行为可能随站点更新。

- 正文优先展示已加载的帖子，再请求 statuses/show，长文用 statuses/extend 补全，引用原文可另开详情。
- 一级评论使用 comments/hotflow，读取 data.data。楼中楼使用 comments/hotFlowChild，读取直接返回的 data 数组，按 cid 隔离。热度序保留服务器顺序，时间序在已加载项内按时间排列。
- api/statuses/repostTimeline 和 api/attitudes/show 分别按页码读取转发和赞。评论与楼中楼用 max_id 和 max_id_type，不能拿页码替代。
- 写操作只由用户主动触发，真机测试不提交评论、不转发、不点赞。

## 0.2.0 的实现

|入口|代码与行为|
|---|---|
|路由和返回|[FeedScreen](../app/src/main/java/dev/sharerr/FeedScreen.kt) 的卡片和计数调用 [HomeModel.showPost](../app/src/main/java/dev/sharerr/HomeModel.kt)。详情页按进入顺序保存，引用原文单独入栈。返回时先关预览或编辑框，再退出楼中楼或弹出当前微博。退出最后一篇后释放详情请求使用的浏览器，按分组锚点恢复首页。|
|正文与会话|[DetailModel.reloadBody](../app/src/main/java/dev/sharerr/DetailModel.kt) 先显示已有正文，再通过 [WeiboWeb.show / expand](../app/src/main/java/dev/sharerr/WeiboWeb.kt) 更新正文和引用长文。页面渲染不依赖网页布局。请求仍需要系统 WebView 和对应账号的移动站会话。|
|列表|[ThreadQuery.path / ThreadPage.parse](../app/src/main/java/dev/sharerr/DetailData.kt) 区分各列表的响应结构和游标。ThreadState.fetch 保留各标签的列表位置，按 ID 去重，空结果和重复游标终止分页。刷新失败可重试原请求。|
|滚动与楼中楼|[DetailScreen](../app/src/main/java/dev/sharerr/DetailScreen.kt) 通过 LazyColumn 的 stickyHeader 吸顶。加载中或列表太短时为标签下方保留一屏的剩余高度。点折叠区时传入根评论，点具体回复时额外传入回复 ID，打开后高亮。|
|预览|[Gallery](../app/src/main/java/dev/sharerr/Gallery.kt) 在首页、正文、引用和评论图片间共用。优先加载大图，失败后回退到缩略图。左右翻页、位置计数、双击和双指缩放、放大后平移、单击或纵向滑动退出。|
|写入|Draft.action 区分评论、回复及转发。详情或评论右侧的心形直接触发相应请求，首页的心形只打开列表。提交前在原会话内检查登录状态及账号，提交中防重复点击，失败不自动重发。遇到超时，建议刷新核对后再决定是否重试。|

## 验收记录

- 真机使用已有登录。打开首页微博，核对正文、引用原文和真实评论，双图预览从 1/2 横滑至 2/2。点引用进入原文，点内嵌回复打开共 3 条回复的楼中楼，看到根评及选中项高亮。验证了转发、赞列表和逐层返回。
- 首轮发现切到短列表时正文回弹。修复后覆盖安装 0.2.0，真机从 1 条评论切到 3 条转发再切回，标签全程吸顶。核对引用长文已展开，右滑返回后首页分组和阅读位置保持。未在最后一次覆盖后重复首轮所有动作。
- 本地单元测试 14 项通过，其中 [DetailTest](../app/src/test/java/dev/sharerr/DetailTest.kt) 8 项。API 37 只读模拟器共 5 项通过，其中 [DetailDeviceTest](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 使用固定数据验证楼中楼、排序切换、短列表和空列表吸顶、分页去重、编辑框取消和预览滑动。构建和 Lint 通过，仍有一条 AndroidX WebKit 对 onRenderProcessGone 的警告，WeiboClient 已覆盖该回调。
- 本次未向真实账号提交互动。热度使用接口顺序，时间排序只作用于已加载内容。视频、个人主页等入口仍用微博网页。原版会员徽章、部分表情、完整操作菜单与过渡动画仍有差异。
