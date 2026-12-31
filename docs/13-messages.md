# 13 · 消息、头像转场和媒体网格

## 0.6.3 字号调整

[MessageScreen](../app/src/main/java/dev/sharerr/MessageScreen.kt) 的消息首页标题使用 18 sp，分类入口 16 sp，会话名 15 sp，摘要和搜索框 13 sp，时间 11 sp。分类和会话行仍为 68 dp，头像与图标仍为 48 dp。私信正文和输入框改为 15 sp。互动正文跟随阅读字号，默认小一档。保留系统字体缩放。

真机测得三条分类文字的左边界均为 216 px，中心纵坐标为 570、774、978 px，行距仍为 204 px。只核对首页入口，私信列表、互动页、聊天页使用模拟器测试数据验证。

## 从 Share 的入口追到请求

沿用 [分析工程的定位记号](01-architecture.md)。方括号前是 DEX 编号，括号内是方法偏移。混淆名保留原样，语义由资源引用、数据字段和调用方交叉推断。

|原版入口|调用关系和页面职责|
|---|---|
|消息首页|`ooOo0oo0.O000000o` 1[7c7dfc] 组装入口和角标，字符串资源 0x7f120837 至 839 分别指向 @我的微博和评论、收到的评论、收到的赞，另有陌生人和群消息分支。1[7c7d90] 控制计数文本和可见性。`onClick` 1[7c84f4] 按入口标记分发至 StatusNotifyActivity、DirectMessageChatActivity 或移动站。|
|收到的互动|`module.statusnotify.StatusNotifyActivity.onCreate` 1[5550ec] 创建四种 Sj 参数并装入 ViewPager。`onNewIntent` 1[555224] 切换当前页。`Sj$O00000Oo` 1[461bcc] 定义六类互动，另两类发出的评论和赞由 `StatusMyBehaviorActivity` 1[554ef4] 使用。|
|请求分派|`Sj.O00000Oo` 1[461dc0] 设置 since_id、max_id、filter_by_author、count。`Lj.apply` 1[37add8] 转至 jA 的评论、评论提及和赞，`rf.O000000o` 2[38f584] 转至 jA.O000OOoO 取微博提及。`Dj` 1[355230] 与 `Ej` 1[358048] 对类型分别处理。|
|私信列表 → 聊天|`ooOo0ooO.apply` 1[7c88a8] → jA.O00000oo 拉会话。`DirectMessageChatActivity` 1[537788] 传 session_model、user_info、sendContent 和 from_stranger_msg_box，1[537940] 另处理群聊，1[537a38] 初始化。个人页 `onClick` 1[542e44] 也直达聊天。|
|会话内容|`ooOoo000.apply` 1[7cb73c] → jA.O000OOo 取 conversation。另一路 1[7cbeac] 提及 public_conversation、conversation 和 msgs，消息包含 id、sender_id、recipient_id、text、content、attachments、created_at 和 dm_type。|
|提醒|`RemindWorker.O0000o0` 1[560668] 经 RxWorker 调用 So 并串接 Wo、Vo。`No.apply` 1[384964] → jA.O00000oO 查询计数。1[78ee50] 的模型区分 dm、陌生人、关注、评论、两种提及和赞。1[67aff0] 监听 remind_unread_type。1[7d7d90] 组装不同入口的通知。|
|已读|1[7d7cc0] 按 dm、msgbox、attitude、follower、mention_status、mention_cmt、cmt 选择类型并将 value 置零，调用 jA.O000o0o0。查询计数和写回是两个动作。|
|头像|`PersonalHomepageActivity` 1[540650] 检查源视图可见性，传 startTransition 与 finishTransition，调用 ActivityOptions.makeSceneTransitionAnimation。1[5432bc] 在 onCreate 绑定目标 ImageView 的 transitionName。|
|图片|Yl 的 1[47f9c4]、1[47fa88] 分别给 ValueAnimator 设 350 ms。图片和下标的传递见 [预览分析](11-media.md)。这里的时长不能用于推断头像所用的系统动画时长。|
|多媒体|`Gg$O00000oO` 1[3610dc] 读取 getMaxGridCount，设置 setGridCount 与 setExtraImageCount。显示格数与原始媒体数分开。|

原客户端 jA 的服务索引见 [接口表](05-api.md)，重点为 42198、42205、42221、42248、42265、42218、42263、42212、42215、42290。ShareRR 继续使用当前账号的微博移动站会话。

## 与移动站的对应

对照公开的 [路由和未读计数](https://h5.sinaimg.cn/m/weibo-lite/js/app.e5a067e2.js)、[互动类型](https://h5.sinaimg.cn/m/weibo-lite/js/msg.202b4a2a.js)、[会话列表](https://h5.sinaimg.cn/m/weibo-lite/js/msglist.313c1782.js)、[互动列表](https://h5.sinaimg.cn/m/weibo-lite/js/msgsublist.fbf01261.js) 和 [会话页](https://h5.sinaimg.cn/m/weibo-lite/js/chat.5eca4190.js)。这些路由可能随移动站升级变化。

|页面|同源请求|读取方式|
|---|---|---|
|消息角标|`/api/remind/unread`|mention_status 与 mention_cmt 分开，叠加 cmt、attitude 和 dm。|
|消息首页、未关注人|`/message/msglist`、`/message/notelist`|page 从 1 开始。读取 user、scheme、text、created_at、unread。只从会话路由提取合法的数字 uid 或 gid。|
|@我的微博、@我的评论、收到的评论、收到的赞|`/message/mentionsAt`、`/message/mentionsCmt`、`/message/cmt`、`/message/attitude`|依次分页。列表可能直接在 data，或嵌套为 data.data 和 maxPage。评论指向 status，微博可包含 retweeted_status。|
|我发出的评论|`/message/myCmt`|与收到的评论分别保留列表状态。|
|单聊、群聊|`/api/chat/list`、`/api/groupchat/list`|uid 或 gid、count，向前翻页分别用 max_id 或 max_mid。响应中 msgs 和 users 分离，两种会话顺序相反。|
|发送文字|`/api/chat/send`、`/api/groupchat/send`|由用户点击发送或在开启回车发送后按回车，字段为 uid 或 gid 和 content。提交前在登录环境内重新核对账号。|

移动站的列表请求可能影响服务器已读状态。只在用户选中对应分类或会话后读取内容，前后台提醒仅需未读计数。测试使用隔离样本，不自动发送真实消息。

## ShareRR 0.5.0 的实现

### 消息首页和会话

在 1200 × 2608、3 倍密度的真机上，原版深色主题使用 56 dp 工具栏和 46 dp 底栏。搜索框左右各 16 dp，上间距 12 dp，高 32 dp。下方三行各 68 dp，图标直径 48 dp，文字从左侧 72 dp 开始。原版标题旁是清扫图标。ShareRR 点这里可清除本地提示、看发出的评论或进入设置。

1. [FeedScreen](../app/src/main/java/dev/sharerr/FeedScreen.kt) 保留抽屉和底栏。点信封进入 [MessageHome](../app/src/main/java/dev/sharerr/MessageScreen.kt)，先显示常用入口，再拉取会话摘要。搜索范围是已加载的会话和摘要。下拉刷新，列表末尾可加载更多。
2. [MessageCenter](../app/src/main/java/dev/sharerr/MessageModel.kt) 按账号管理分类、页码、未读数和阅读位置。交互列表支持切换标签和左右滑动，停稳后读取目标分类。进入微博可继续查看正文和评论。回复按钮把被回复的评论 ID 交给已有编辑器。
3. [MessageData](../app/src/main/java/dev/sharerr/MessageData.kt) 保留数字 ID 的原始精度，解析发件人、上文、时间、图片和会话目标。私信按最新在前存储，界面从底部排版。打开后在前台每 10 秒取增量，向前加载历史时按消息 ID 合并。新会话允许服务端只返回标题和用户表。
4. [WeiboWeb](../app/src/main/java/dev/sharerr/WeiboWeb.kt) 在读取消息及提交私信前核对当前 UID。会话正文只保留在对应页面内存中，不写入时间线快照，关闭页面取消刷新，切号销毁旧的消息状态。图片仍沿用应用的媒体缓存。文字要由用户点击发送，返回结果不明确时保留草稿，不自动重发。不支持的附件可由用户在网页继续处理。

### 提醒

[MessageAlerts](../app/src/main/java/dev/sharerr/MessageAlerts.kt) 在账号核验通过且应用处于前台时约每分钟检查一次。计数查询失败时保留上次结果，提醒类型可在「设置 → 消息设置」选择。已打开的分类按成功读取时的计数扣减，清扫操作只在本地消除提示，不提交原版的置零接口。重新登录或服务端计数变化后以服务端结果为准。

系统通知默认关闭。主动开启时按需请求 Android 通知权限，JobScheduler 在有网络时约每 15 分钟检查当前账号，系统省电策略可能延后执行。通知只显示条数，点击打开消息首页。相同计数不重复通知。关闭提醒会取消任务和本地通知。系统重启后重新启动应用可恢复调度。

### 转场和九宫格

- [Motion](../app/src/main/java/dev/sharerr/Motion.kt) 在点击时获取头像的窗口坐标，测量目标头像，在两点间平移和缩放。转场中隐藏原头像，保留上个页面，返回时反向播放。头像时长选用 350 ms，属于 ShareRR 的近似值。
- [Gallery](../app/src/main/java/dev/sharerr/Gallery.kt) 用 350 ms 在缩略图裁切框与全屏等比图之间插值。原图未就绪时可复用网格中已显示的图。翻页后按当前图片位置收回。没有对应可见格时缩放淡出。主页相册、封面、评论和私信图片也传入来源位置。
- [MediaPanel](../app/src/main/java/dev/sharerr/MediaPanel.kt) 仅对单条微博的展示网格取前九项。图片索引和视频播放列表仍基于整条微博。第九格显示超出数量，图视频混排时提供两个入口，避免第十项以后才出现的视频无法播放。独立相册保留完整列表。

## 验证范围

真机对照了原版与 ShareRR 消息首页、头像进入主页、返回、消息设置和回到时间线。三项入口文字的纵坐标相差约 1 px。只核对入口与加载状态，不导出私信或打开真实会话和互动分类。私信发送、分类翻页、头像消影、通知与九宫格使用本地测试数据验证，真实账号的写入、群聊和后台长时间到达率未验证。

测试入口为 [消息数据和状态测试](../app/src/test/java/dev/sharerr/MessageTest.kt)、[界面回归](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 和 [通知检查](../app/src/androidTest/java/dev/sharerr/AlertDeviceTest.kt)。通知检查只在已授权、无登录账号的测试模拟器上执行。

|检查|结果|
|---|---|
|JVM 测试|33 项通过，包括新建空会话、分页重叠、过期响应、未读分类和发送失败后保留草稿。|
|Android 37 模拟器|12 项通过。混排用例含 12 张图及最后 1 段视频，网格显示 +4，能进入第 9/12 张，也能选到隐藏的视频。另用像素采样确认静止头像在转场期间隐藏，返回后恢复。|
|系统通知|用模拟计数验证分类过滤、锁屏隐私级别、相同计数去重、周期任务注册和关闭。没有修改真机通知权限。|
|静态检查|Android Lint 0 错误，保留 1 条 WebViewClient 生命周期警告。WeiboClient 已覆盖 onRenderProcessGone。文档链接和 DEX 偏移通过 scripts/check.py。|
|真机安装|版本 0.5.0，versionCode 5，包名 dev.sharerr。覆盖安装后复核安装包与本地 APK 的 SHA-256 相同，返回时间线。|

## 微博群链接

0.8.18 在同一条微博中对照了原版 Share 和 ShareRR。原版打开「群信息」，旧版 ShareRR 将链接交给浏览器，移动站中转页提示「请求失败」。

- 原版群路由从 `group_id`、`id` 或 `containerid` 取群号。正文中的 `weibo.com/p/230491<群号>` 与移动站的 `/client/version/group?containerid=230491<群号>` 使用相同的容器前缀。只在容器形式下去掉一次前缀。
- [链接解析](../app/src/main/java/dev/sharerr/ChatGroupLink.kt)还识别 `sinaweibo://groupinfo`、`sinaweibo://groupchat` 和微博聊天页的 `check_gid`。限定域名和路径，外层跳转最多解析两层。普通用户、话题和网页仍按原有逻辑处理。
- [群资料读取](../app/src/main/java/dev/sharerr/GroupCardWeb.kt)沿用微博网页聊天的查询方式。用当前账号的 WebView 请求 `webim/query_group.json`，只请求五名成员预览，核对群号后显示。另用 `webim/groupchat/is_members.json` 查询成员身份，结果缺失时参考群主、预览和当前账号已有的群会话。打开资料页不请求聊天记录。
- [群信息页](../app/src/main/java/dev/sharerr/ChatGroupScreen.kt)允许刷新、查看个人主页和进入已加入的群。0.8.18 将入群申请交给官方微博处理，0.8.20 增加下述流程。

### 0.8.20 入群和群聊

原版 Share 的 `groupchat/join` 请求使用 `id`、`uids`、`validate_type`。ShareRR 复用当前账号的网页会话，按微博网页聊天的入群流程处理。

- [入群条件](../app/src/main/java/dev/sharerr/GroupJoin.kt)以群资料的 `validate_type` 为准。1 直接加入，4 转微博确认特殊资格。普通审核群可填写申请理由。人数已满和已知的关注、铁粉限制会显示提示。
- 用户确认后先检查成员身份，提交前核对当前账号，在 WebIM 同源页面向 `groupchat/apply_join.json` 提交群号。需要审核时附带 `msg`，不附加关注操作。超时不重发。仅当成员身份已确认时自动打开会话。申请状态保存在当前账号的消息模块内，重新启动后以服务端成员身份为准。
- 群消息沿用移动站的群列表、发送和上传接口。文字发送回执按群号和发送者过滤。拉取新消息沿用上次列表游标，避免跳过其他成员同时发送的消息。新打开的群在当前会话内保留在消息列表，退出群聊后移除。
- [模拟用例](../app/src/test/java/dev/sharerr/GroupJoinTest.kt)覆盖加入、审核、异常、回执、增量消息和会话重开。未用真实账号提交入群申请或收发群消息。

### 群消息中的微博、链接和图片

- [消息内容解析](../app/src/main/java/dev/sharerr/ChatContent.kt) 读取移动站附件、图片列表及网页聊天的 `url_objects`。分享微博优先用原微博 ID 打开详情，链接卡片沿用正文跳转规则。保留配文，只有与卡片地址完全一致的独立链接和已有图片的「[图片]」占位会隐藏。
- 移动站返回链接或缺失附件时，群会话可以通过当前账号的 WebIM `groupchat/query_messages.json` 补充同页内容。只更新群号无冲突且消息 ID、发送人匹配的现有行。失败或超时沿用原消息。没有可用图片地址、只返回文件标识的附件仍需在微博查看。
- 同一条消息的图片可左右翻页。长按卡片支持引用、复制和提及，聊天记录的链接分类也收录卡片。撤回成功时一并移除图片和卡片。
- 打开群成员时按网页版的 `query_group.json` 请求最多 5000 名成员，合并聊天记录里的用户。记录可能包含已退群用户。提及操作只在草稿里加入昵称。群资料页仍只加载五人预览，有公告时展示公告。

### 群通知

消息首页和群聊列表都可以打开[群通知](../app/src/main/java/dev/sharerr/GroupNotifications.kt)。进入页面时使用当前账号请求 WebIM 的 `groupchat/query_sys_messages.json`，携带 `query_sender=1` 和 `query_group_info=1`。翻页用最早通知的 ID 作为 `max_mid`，去掉重复项。失败时保留已加载的列表并支持重试。

类型 499 的通知兼容对象和 JSON 字符串。类型 421 显示入群申请人、理由和处理状态。点群名查看群资料，点申请人查看个人主页。0.8.36 起可确认同意或拒绝待处理的入群申请。请求前重新检查管理员身份及账号，返回的群号、消息 ID 和处理状态均需吻合。

## 0.8.36 群聊与私信

### 与 Share 3.9.6 的对照

- 从 `DirectMessageChatActivity` 1[537788] 追到适配器 `ooOO0oOo` 1[7bbfcc]，1[7bc12e] 引用 `ik.xml`（0x7f0d0157）。文字气泡按 16 sp、水平内边距 12 dp、垂直内边距 10 dp 排版。`id.xml` 和 `im.xml` 使用图片气泡，`ip.xml` 的分隔提示为 11 sp，两侧有横线。ShareRR 在 Compose 中复现这些布局特征，并保留本应用的主题色。
- 原版的本群昵称提交点 1[7cb312]、1[7cb322] 传入 id 和 nick，服务索引见 [42312](05-api.md)。群消息设置见 2[1c994e]。结合微博网页聊天的请求字段，[群设置](../app/src/main/java/dev/sharerr/RoomSettings.kt) 提供本群昵称、群免打扰、邀请、公告和成员管理。资料页预览只查五人，打开成员目录后按 WebIM 的全员查询读取最多 5000 人，合并群昵称表。微博返回不完整时，在群资料的成员列表底部标出数量差异。
- 对群成员关系、公告或权限的修改均需确认。[提交前](../app/src/main/java/dev/sharerr/GroupCardWeb.kt) 重新查询群身份和权限，失败或超时不自动重发。群通知只允许处理状态为 1 的类型 421，提交前核对管理权限。调用结果仍受账号权限和微博服务限制。

### 收消息与回复

会话停留在前台时每 4 秒检查增量。消息首页位于顶部、无搜索和子页面时每 20 秒检查新摘要。查历史时保留滚动锚点。优先使用服务端已读 ID，缺失时按打开会话时的未读计数定位。点会话菜单里的阅读位置或引用，每次最多往前查 5 页，可继续点击。

结构化引用按原消息 ID 定位。网页聊天和本机的文字引用单独显示，在已加载范围内按作者及摘要唯一匹配。移动站发消息仍使用可读的引用文字，避免依赖未核实的发件字段。对方客户端的展示方式可能不同。

长按私信可在订阅和普通分类间切换，按账号保存。系统通知和消息红点的分类可以分别选择，升级时沿用原有选择。系统通知仍为用户主动开启，后台只检查数量。

[本地测试](../app/src/test/java/dev/sharerr/ChatUpgradeTest.kt) 与模拟器使用测试数据，未对真实群执行管理操作或发送消息。
