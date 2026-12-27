# 12 · 个人主页与设置

## 原版 Share 3.9.6

沿用 [01 的 APK 样本](01-architecture.md)。下列偏移对应外层 classes.dex 的 code_item。真机观察使用深色模式，未修改原版设置。

|范围|入口和证据|
|---|---|
|个人主页|从详情头像进入 PersonalHomepageActivity。`1[5405d8]` 传 userInfo、lfid 和 bundle，`1[541e90]` 解析参数与深链。onCreate `1[5432bc]` 初始化系统栏、视图和 ld。`1[540d20]` 绑定资料和认证，`1[541a28]` 处理 userInfo、jsonUserInfo、tabsInfo 和时间线。|
|偏好导航|SettingActivity.onCreate `1[54a3a0]` 创建 Xb 并提交 Fragment 事务。Xb `1[47ab28]` 含 SettingChildActivity 的页面跳转。Wb.onSharedPreferenceChanged `1[47825c]` 识别图片和视频质量变化。|
|主题|ThemeListActivity.onCreate `1[555744]` 注册事件，_b `1[486018]` 读 theme_app，字符串缺省值 elegant_purple。`1[48759c]` 读 night_shade_mode。缺省主题与用户当前选择的夜间黑是两个概念。|
|时间线|_b `1[4863b8]`、`1[486ea8]`、`1[486934]` 对应 font_size、font_spacing_value 和 avatar_style。`1[487994]`、`1[487a10]`、`1[487b5c]` 分别控制卡片、分隔线与留白。`1[48790c]`、`1[487ab8]`、`1[487c50]` 控制头像、图片与名字加粗。|
|过滤|[BLACK_LIST 表](06-schema.md) 有 KEY、UID、INFO、TYPE、STATE、BLACK_TYPE。O000.call `1[38b7f0]` 引用 Key 列。_b `1[4861cc]` 写入 SharedPreferences 字符串集合 black_hide_content_set 并 apply，`1[4873c4]`、`1[48738c]`、`1[487354]` 检查 1、2、3。Tg `1[469514]` 和 hh `1[660648]` 读取不同开关。仅由这组证据无法完整确定原版枚举含义。|
|缓存|基本设置显示图片缓存用量。PA `1[453eb4]` 读取磁盘缓存大小，`1[453c9c]` 初始化 80 MiB 的 image 工厂，详见 [11](11-media.md)。|

实机上，个人页封面约 150 dp 高，头像横跨封面下沿，资料区显示关注、粉丝、介绍、认证和关系按钮。标签从左到右为关于、微博、相册、精选、视频，默认显示微博。侧栏下方依次为主题风格、夜间模式和设置。设置首页使用常规设置、显示设置和其他分区。隐私设置内有黑名单、关键词屏蔽。微博样式页顶部是示例卡片，行距用滑杆，开关混用复选框与开关。

## ShareRR 0.4.0 实现

|功能|实现与边界|
|---|---|
|头像跳转|[HomeModel.showPerson](../app/src/main/java/dev/sharerr/HomeModel.kt) 从时间线、详情、评论、楼中楼和账号侧栏接收 UID。详情和个人主页共用一个页面栈，返回时关闭最上层的任务，切换账号时清空整个栈。|
|头像加载|[Avatar](../app/src/main/java/dev/sharerr/Avatar.kt) 按用户 ID 记录最近一次加载成功的 Coil 内存缓存键。刷新、更换图片地址或进入个人主页时，先复用该用户的缩略图，再换成新图。无缓存时加载期间保留空白底色，缺图、关闭头像或加载失败且无可用图片时才显示首字。|
|资料与微博|[ProfileModel](../app/src/main/java/dev/sharerr/ProfileModel.kt) 先用入口头像和昵称做转场，再由 [WeiboWeb](../app/src/main/java/dev/sharerr/WeiboWeb.kt) 在当前账号下请求 api/container/getIndex。type=uid 和 value 请求 userInfo 及 tabsInfo。校验 UID 后使用微博标签的 containerid 读取卡片，缺失时尝试 107603 加 UID。解析 cards 与 card_group 下的 mblog，优先用 since_id，缺失时换页码，按微博 ID 去重。资料和包含置顶帖的首屏按接口顺序一次显示。仅首次请求微博失败时显示本地已有帖子，刷新失败保留上次完整列表及分页位置。|
|主页交互|[ProfileScreen](../app/src/main/java/dev/sharerr/ProfileScreen.kt) 让五个标签共用封面、头像、资料区和吸顶标签栏。点击标签或在内容区横滑时，分页内容和下划线同步移动，每个标签独立保存阅读位置。相册和视频从已加载微博及其引用中提取，精选按赞、评论和转发之和排序。这些标签不代表官方全量相册或精选榜。关系按钮进入微博网页，信封进入消息页，不会直接关注、取消关注或发送消息。|
|显示设置|[SettingsScreen](../app/src/main/java/dev/sharerr/SettingsScreen.kt) 提供基本设置、流量控制、隐私设置、阅读习惯、微博样式、布局样式、主题风格及缓存管理。主题可选日间、夜间和跟随系统。样式页复用真实卡片，调整字号、间距、头像、名字、来源、卡片、留白和操作区时即时预览。|
|持久化|[PreferenceStore](../app/src/main/java/dev/sharerr/Preferences.kt) 将外观和行为偏好保存在客户端的独立 SharedPreferences，首次沿用此前的深色外观。规则以 UID 隔离，退出账号时清理该账号规则。没有迁移或改写原版 Share 的偏好。|
|过滤|只在本机应用规则，不修改微博平台的黑名单。正文关键词和来源采用忽略大小写的子串匹配，用户按 UID 或完整昵称匹配。可编辑、停用或删除规则，选择是否检查引用、评论与个人主页。默认不过滤转发，不改写原始缓存。直接打开指定微博仍可阅读。|
|缓存|图片调用 Coil 的内存和磁盘清理，视频按 Media3 资源键移除。两者统计磁盘占用并影响 ShareRR 内所有账号。时间线清理只删除 [LocalStore](../app/src/main/java/dev/sharerr/LocalStore.kt) 中当前账号的首页与分组列表文件，并重置当前列表。登录状态、分组、锚点、规则和用户保存的文件均保留。清理前有确认框。|

原版透明或自定义背景、自动定时换肤、完整通知与音效设置、会员标识、部分动画和关系管理尚未复刻。首版以可用的入口为主。

## 验收

### 0.6.1 头像与主页

- [ProfileModelTest](../app/src/test/java/dev/sharerr/ProfileModelTest.kt) 控制接口返回时机，检查资料、置顶帖和普通微博一次显示，验证分页、失败重试及空主页。
- [DetailDeviceTest](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 在模拟器暂停高清头像加载并采样屏幕像素，检查同一用户的旧图保留、不同用户同名时的隔离、失败后的首字占位。拖动分页时检查下划线中间位置，切换五个标签后验证吸顶与阅读位置。
- 真机下拉刷新时间线，点击头像进入主页，依次点关于、相册、精选、视频、微博。标签文字在五页的纵向范围均为 1158 至 1239 px，返回后可见作者行位置与进入前一致。置顶帖延迟返回使用模拟数据验证。

### 0.4.0 首版

- 真机通过正文头像打开作者主页并读取真实账号资料、微博和关注状态。相册加载后打开第 2 张图，返回切至视频标签，滚动后点进详情再返回，标签和位置保留。进入微博样式、缓存统计及关键词屏蔽页，没有清理手机缓存，也未更改关注关系。
- 修复第一轮发现的封面色块后重新覆盖安装，复查正文头像、关于页、评论头像和逐层返回。手机上的 0.4.0（versionCode 4）与本地 APK 的 SHA-256 一致。
- 共 26 项单元测试和 8 项模拟器测试通过。[PreferencesTest](../app/src/test/java/dev/sharerr/PreferencesTest.kt) 检查规则、设置恢复、UID 和分页。[DetailDeviceTest](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 点击头像、切页、返回、打开设置、切换今夜白及卡片开关并重读配置。[DeviceTest](../app/src/androidTest/java/dev/sharerr/DeviceTest.kt) 使用独立数据验证清除时间线后账号、分组、位置、规则及另一账号缓存仍在。未在手机上执行破坏性清理，未验证图片与视频清理后的实际回收量。
- Lint 0 错误，AndroidX WebKit 仍报告一条 onRenderProcessGone 警告。WeiboClient 已实现该回调。

