# 09 · ShareRR 0.1.0 实现与验证

本文记录首版首页与账号功能。正文、互动列表、图片预览和写入入口已在 [0.2.0 详情页](10-detail.md) 中更新。

## 0.8.13 底栏与侧栏导航

默认底栏和「恢复默认」共用时间线、消息、搜索三个入口。已保存的自定义顺序继续生效。时间线顶栏只保留侧栏、分组标题和发微博，搜索首页在底栏。点搜索框或再次点击当前搜索标签才唤起键盘。

- [HomeNavigation](../app/src/main/java/dev/sharerr/HomeNavigation.kt) 按底栏顺序显示横向分页，最多五项。除默认页面外，热门微博、我的微博、收藏、扫一扫、草稿箱、浏览历史和特别关注也参加翻页。发微博需要点击，划过时跳过该按钮，避免误开编辑器。
- [HomeModel](../app/src/main/java/dev/sharerr/HomeModel.kt) 按账号保留各标签的列表和搜索状态，正文等二级页面叠加在当前标签上。划动中可显示相邻页面，落到该标签才启动首次数据请求。移除标签或切换账号时释放对应页面。
- 在时间线右滑可打开左侧栏。如果左侧还有其他标签，从左边缘右滑打开侧栏，在页面中间右滑切换标签。点侧栏菜单、设置或子页时，整页从右侧滑入，返回时向右滑出。时间线里的头像、图片及正文继续沿用各自的转场。

## 0.8.10 首屏图片和正文一起显示

0.8.9 命中时间线缓存时提前标记了首屏已呈现，图片解码随后才完成。这一版由 [HomeModel](../app/src/main/java/dev/sharerr/HomeModel.kt) 恢复列表，保留跳过登录校验、分组同步和时间线刷新的路径。首屏的显示时机统一交给 [FeedOpening](../app/src/main/java/dev/sharerr/FeedOpening.kt)。

- 冷启动和切换账号时，列表先定位到已保存的微博和像素偏移，加载画面下的真实卡片按最终尺寸请求图片。首屏等待头像、配图、视频封面、引用内容和文章封面。屏幕外及底栏完全挡住的图片不参与等待。
- [头像](../app/src/main/java/dev/sharerr/Avatar.kt) 和 [配图](../app/src/main/java/dev/sharerr/MediaPanel.kt) 复用 Coil 的内存与磁盘缓存。有两种尺寸时，先按画质偏好尝试本地图片，再查另一种尺寸。两种都不可用才联网。显示后保留同一个图片请求，避免再次替换。
- 可见图片加载成功或确定失败后，等待绘制和布局稳定，再移除遮罩。等待上限为 4 秒，超时的图片仍可继续加载。切换分组、手动刷新、从正文返回沿用已经呈现的列表。

0.8.10（24）通过 87 项单元测试和 24 项 API 37 模拟器专项测试。[首帧测试](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 把头像与缩略图写入 Coil 磁盘缓存，设置优先原图并恢复到第二条微博、偏移 24 px。分两步放行图片读取，检查仅头像就绪时仍有遮罩，第一帧及后续两次截图中头像和配图像素一致。两张图都从磁盘读取一次，没有触发时间线请求。真机保留数据覆盖安装，版本和 SHA-256 核对一致，未启动应用。

## 0.8.9 缓存启动和底部导航

冷启动、切换账号和切换分组统一优先恢复本地数据。下面的 0.8.3 和 0.8.8 记录保留各版当时的行为。

1. [HomeModel](../app/src/main/java/dev/sharerr/HomeModel.kt) 用账号配置和分组 ID 读取快照。有效的空列表也算命中。命中后直接显示，不检查在线身份、不拉分组目录、不刷新时间线。旧版「启动时刷新首页」已移除。首条可见微博的 ID 和像素偏移仍按账号和分组分别记录。
2. 文件缺失或损坏时才联网核对身份、获取首屏。缺少自定义分组缓存时，先核对分组是否仍存在。若分组已删除，再检查「全部微博」的本地缓存。主动刷新和加载更多前仍需确认会话。缓存启动后，未缓存的图片按需补齐，已开启的前台未读轮询等到下一个 60 秒周期再执行。
3. 原版 Share 的 `StatusActivity.O00O00o` 1[54e774] 将 `navigation_hide_on_scroll` 1[48757c] 传给 `BottomNavigationBehavior`。它根据滚动方向与速度切换状态，预滚动分支 1[56c610] 比较正负 30 px，动画分支 1[56c450] 设置 300 ms，通过 1[3e08e4] 改变纵向位移。底部标签在 1[54d354] 绑定 ViewPager，2[3a51d0]、2[3b64c0] 和 2[3c43cc] 调用 `setCurrentItem`。
4. [HomeNavigation](../app/src/main/java/dev/sharerr/HomeNavigation.kt) 按时间线实际滚动距离累计，同方向满 10 dp 后，底栏和分组按钮用 300 ms 一起下移或复位。两者叠在列表上，动画不改变列表高度。底栏高 46 dp，背景和图标使用顶栏的主题色。
5. [FeedScreen](../app/src/main/java/dev/sharerr/FeedScreen.kt) 保留列表状态。时间线与消息使用横向分页，方向跟随两个标签在设置中的顺序。点击或滑动完成后才打开消息，短滑取消不会请求会话。发微博、搜索等自定义快捷入口仍执行原有操作。

验证包为 ShareRR 0.8.9（23）。87 项单元测试、20 项 API 37 模拟器专项测试通过。[账号和缓存测试](../app/src/androidTest/java/dev/sharerr/DeviceTest.kt) 覆盖停在顶部、空列表、手动刷新时会话失效、首次无缓存、切换账号和旧请求晚到。[界面测试](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 在自定义分组第 17 条、偏移 47 px 处启动，用截图检查日间主题顶底栏取色与按钮显隐。另测短滑取消、换页往返、调换标签顺序、系统返回和关闭自动隐藏。真机覆盖安装并核对了版本与 SHA-256，交互验证在模拟器上完成。

## 0.8.8 切换分组

[HomeModel](../app/src/main/java/dev/sharerr/HomeModel.kt) 在同一账号内切组时，先查最近浏览的分组，再从 [LocalStore](../app/src/main/java/dev/sharerr/LocalStore.kt) 读取对应文件。命中任一层就一起更新标题和列表，跳过登录校验、分组目录请求和时间线刷新。已成功加载的空分组也能命中。文件缺失或无法解析才请求首屏，失败时保留原列表，支持重试。启动刷新设置仍用于冷启动和切换账号。

最近浏览的列表只保存在当前账号的内存中，最多保留 8 个非当前列表、合计 4,000 条微博。超出上限优先移除最早离开的列表，磁盘缓存继续可用。切换账号、退出当前账号和清理时间线缓存时清空内存列表。原创、相互关注、图片、视频和本机分组共享「全部微博」的数据，按各自的分组标识记录微博 ID 和像素偏移。

[FeedScreen](../app/src/main/java/dev/sharerr/FeedScreen.kt) 按保存的位置创建列表。恢复到列表末尾附近时，预加载会等到继续向后滚动。下拉刷新、双击标题和加载更多沿用已验证的账号会话。会话失效后、切换账号或从网页版返回时仍需核对身份。切组时未缓存的头像和配图仍按图片设置加载。

时间线、消息、微博正文和账号管理去掉了顶栏投影或分隔线。切组等待超过 180 毫秒时，标题旁的下拉标记变成小圆形进度指示器，原来的横向进度条已移除。标题和操作按钮的位置保持不变。

验证包为 ShareRR 0.8.8（22）。86 项单元测试、17 项 API 37 模拟器专项测试通过。[请求计数测试](../app/src/androidTest/java/dev/sharerr/DeviceTest.kt) 覆盖顶部缓存、空组、内存复用、缺失时首次请求、手动刷新、分页、清理缓存和切换账号。[界面测试](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 对比了距列表尾部两条、偏移 47 px 的卡片位置，验证恢复时没有请求，继续滑动才加载下一页。夜间主题下，等待和恢复两种状态均通过顶栏边缘像素检查。真机仅覆盖安装并核对版本与 SHA-256，未测量真机切组耗时。

## 0.8.3 时间线首次显示

旧版启动时会先显示磁盘缓存，接着合并网络首屏。两次列表呈现之间，头像和媒体也会陆续替换占位图，已保存的分组还可能在同步目录后改名或消失。

1. [HomeModel](../app/src/main/java/dev/sharerr/HomeModel.kt) 把磁盘快照留在加载任务里。启动时，若上次停留在微博自定义分组，会先核对目录，分组已删除则使用「全部微博」及其自己的缓存。读取目录最多等 2.5 秒，目录不可用时保留原分组。有缓存时，身份校验、目录和首屏请求共用 6 秒的联网等待上限，失败后展示缓存与错误提示。无缓存时沿用网络层的超时处理。
2. 启用「启动时刷新」且上次在列表顶部时，显示合并后的最新首条。离开顶部后依照仍可见的微博 ID 和偏移恢复阅读位置。关闭启动刷新且有缓存时直接使用缓存。普通下拉和加载更多始终保留原列表。
3. [FeedOpening](../app/src/main/java/dev/sharerr/FeedOpening.kt) 在同一个等待画面下挂载最终列表。[FeedScreen](../app/src/main/java/dev/sharerr/FeedScreen.kt) 首次测量前就按阅读位置创建列表，展示前暂停写入位置与预读。头像、配图、视频封面、引用卡片封面和背景使用页面本身的图片请求。只等待实际落在窗口内的图片。原图加载失败时继续等缩略图，最后等待一帧确认绘制状态。图片等待上限为 4 秒，此后尚未完成的图片仍可在原位置加载。
4. 准备期间隐藏卡片的触摸和辅助功能入口。超过 300 毫秒才显示加载指示器，显示后至少保留 200 毫秒。首屏一经呈现，进入正文、多层返回、下拉刷新、翻页都不会重新遮盖时间线。切换账号会建立新的首屏状态。
5. [启动主题](../app/src/main/res/values/styles.xml) 与默认夜间底色一致。[MainActivity](../app/src/main/java/dev/sharerr/MainActivity.kt) 根据当前主题更新窗口底色。Android 12 及以上还会为下次启动记住当前的浅色、夜间黑、夜间蓝或纯黑底色。

[DetailDeviceTest](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 使用延迟的网络响应、头像和配图，检查缓存不可见、原图失败后回落缩略图、首帧及随后两次截图的像素和正文位置。另测屏幕外的引用图片不阻塞、可见慢图超时后仍可阅读。[DeviceTest](../app/src/androidTest/java/dev/sharerr/DeviceTest.kt) 验证分组失效、离线回退、关闭启动刷新与手动刷新。

验证包为 ShareRR 0.8.3（17）。80 项单元测试、48 项模拟器测试通过。窗口底色改用 AndroidX 的 `toDrawable()` 后，最终 APK 再通过 11 项专项测试，包括首帧取色、慢图、缓存、分组、切号、刷新和详情返回。Lint 无错误，保留 WebView 的既有警告。调试包签名通过，SHA-256 为 `b6b7ea64e14899694404afe93edcbcb95a0496c86bd6320e84d944fc88d48859`。模拟器的首帧测试使用本机图片和模拟的时间线响应，未在手机上验证真实网络的加载速度。

## 0.6.4 时间线下拉刷新

[FeedScreen](../app/src/main/java/dev/sharerr/FeedScreen.kt) 将首页各分组的刷新阈值和指示器最大位移统一为 56 dp。Material 3 将手指位移折半后计算进度，列表在顶部时，手指需要移动的距离从约 160 dp 降到约 112 dp，另有系统识别拖动所需的少量位移。双击标题刷新和其他页面的下拉阈值保持原样。

[DetailDeviceTest](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 在列表顶部注入两次触摸手势。下拉 60 dp 松手后请求次数不变，下拉 135 dp 松手后增加一次。旧阈值下第二次手势不足以触发刷新。

真机在列表顶部下拉 411 px（137 dp），刷新指示器所在区域在拖动和松手后均出现变化，完成后首条微博仍在原位。请求次数使用模拟器的测试接口核对。

## 0.6.2 分组切换

- [HomeModel](../app/src/main/java/dev/sharerr/HomeModel.kt) 将当前分组和微博列表作为同一份状态发布。切换分组时保留当前画面，读到目标分组的缓存或首屏响应后再一起更新标题和列表。切换账号仍会立即清空旧账号的数据。
- 连续切组时，旧请求即使晚到也不能覆盖新分组。没有目标缓存且请求失败时仍留在原组，可以重试。接口确认目标组为空后会显示空列表。
- [FeedScreen](../app/src/main/java/dev/sharerr/FeedScreen.kt) 创建列表时就根据微博 ID 和偏移量定位。标题为下拉标记预留空间，菜单遮罩和悬浮按钮同步淡入淡出。等待新分组超过 180 毫秒才显示进度条。
- 卡片模式下，列表上边距由 16 dp 改为与卡片间距相同的 12 dp。这样恢复非首条微博且偏移为零时，上一条的圆角底边不会露在顶栏下。列表限制在内容区域内，顶栏绘制在上方。
- [DeviceTest](../app/src/androidTest/java/dev/sharerr/DeviceTest.kt) 模拟慢请求、快速切组、请求失败、重试和空组。[DetailDeviceTest](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 检查单击、双击、两种菜单、长标题、标题与内容的更新顺序、阅读位置和顶栏下方的像素。
- 真机在原分组和「全部微博」之间往返。[修复前](images/toolbar-before.png) 能看到上一张卡片的下沿，三个顶栏图标的无障碍边界下端被截到 240 px。[修复后](images/toolbar-after.png) 三个图标的纵向范围都稳定在 192 至 264 px，标题中心保持在 228 px，返回原分组时首行位置保持不变。

## 运行

Android SDK 37、Build Tools 36.0.0、JDK 21、Gradle Wrapper 9.7.1、Android Gradle Plugin 9.2.0。工程使用本机缓存可用的 Compose 和 Material 3 预发布版。手机需要可用的 Android System WebView。可在 Android Studio 直接打开项目，或在根目录执行以下命令。

```sh
./gradlew testDebugUnitTest :app:assembleDebug :app:lintDebug
adb devices -l
adb -s "$DEVICE" install -r app/build/outputs/apk/debug/app-debug.apk
adb -s "$DEVICE" shell am start -n dev.sharerr/.MainActivity
```

用 `adb devices -l` 中的目标序列号设置 DEVICE。调试包仅供个人测试，覆盖安装需要使用相同签名。不要为升级卸载旧版 ShareRR，卸载会清除它的会话和缓存。Share.apk 仅供旧版分析，构建应用不需要它。

## 模块

|文件|职责|
|---|---|
|[MainActivity.kt](../app/src/main/java/dev/sharerr/MainActivity.kt)|账号管理、网页登录界面、网页导航、登录过程中禁用截图|
|[HomeModel.kt](../app/src/main/java/dev/sharerr/HomeModel.kt)|账号选择、登录确认、缓存优先加载、请求取消与版本检查|
|[WeiboWeb.kt](../app/src/main/java/dev/sharerr/WeiboWeb.kt)|隔离的 WebView 配置、登录确认及网页同源 JSON 请求、超时与错误分流|
|[Timeline.kt](../app/src/main/java/dev/sharerr/Timeline.kt)|账号、分组、响应与帖子模型，游标合并和去重|
|[LocalStore.kt](../app/src/main/java/dev/sharerr/LocalStore.kt)|账号元数据、分组、阅读锚点和原子文件缓存|
|[FeedScreen.kt](../app/src/main/java/dev/sharerr/FeedScreen.kt)|深色卡片、图片预览、抽屉、分组、刷新与分页|

## 登录与请求

1. 添加账号时创建新的浏览器配置。用户在 [微博登录页](https://passport.weibo.com/sso/signin?entry=wapsso&source=wapssowb&url=https%3A%2F%2Fm.weibo.cn%2F) 操作，返回移动站后自动检查。也可手动点「完成」。应用不接收密码，不导出 Cookie，也不使用 Share 的包名、签名或客户端凭据。
2. 登录页与数据请求分别使用两个 WebView，共享本应用内同一账号的浏览器配置。读取 [移动站的登录状态](https://m.weibo.cn/api/config) 时仅把 login 和 uid 交给业务层。确认 UID 后尝试读取用户展示资料。浏览器持久化会话。原版 USER 表与密码字段没有迁移。
3. 冷启动先读用户与分组缓存，再验证当前在线身份。旧位置不在顶部时优先保持原位。只有本地缓存不能证明在线有效。网络失败保留旧内容，明确失效需要重新登录。没有实现独立的长期令牌续期。
4. 数据请求限定于微博移动站，首页使用 `/feed/friends`，分组列表使用 `/api/config/list`，分组内容使用 `/feed/group`，向后加载使用 max_id。移动站路由随服务端变化，接口不是已承诺长期兼容的开放 API。可对照[移动站首页前端](https://h5.sinaimg.cn/m/weibo-lite/js/main.b53719c4.js)和[关注时间线字段示例](https://github.com/DIYgod/RSSHub/blob/master/lib/routes/weibo/friends.ts)。
5. 每个服务端分组独立保存数据，原创、互关、图片和视频是基于全部微博的本地筛选。每 200 项一片，最多 2,000 项，合并存入一个原子文件。阅读位置保存帖子 ID 与像素偏移。先后请求按版本隔离，按微博 ID 去重且尊重返回顺序。
6. 支持 MULTI_PROFILE 时最多十个账号。WebView 不支持时只允许一个活动身份。退出会清除该浏览器配置的 Cookie、所属首页缓存与偏好，停用的独立配置在后续冷启动尝试移除。图片库的独立磁盘缓存不随单个账号退出而清空。

## 测试记录

|测试|结果|
|---|---|
|手机 Android 37，1200 × 2608，480 dpi，系统字体 1.1|独立安装成功，保留 Share。用户自行登录并确认列表。实际看到原创、转发和图片，校正了时间行裁切|
|冷启动与覆盖升级|强制停止后重启回到原位置。覆盖安装后保持登录，成功同步 7 个自定义分组|
|标题网格、浮钮菜单、分组数据|两套菜单均已显示。切换自定义分组、下拉刷新、上滑翻页后该组缓存增长，其他列表独立。再次强停重启后恢复该分组和滚动位置，点底栏回顶部|
|[JVM 测试](../app/src/test/java/dev/sharerr/TimelineTest.kt)|6 项通过，覆盖身份校验、嵌套数据、异常、去重、游标、分组、缓存边界|
|[模拟器测试](../app/src/androidTest/java/dev/sharerr/DeviceTest.kt)|3 项通过，覆盖真实访客登录判定、账号与分组缓存隔离、旧请求晚到。最后一项使用测试数据源|
|静态检查|lintDebug 0 错误，1 条 MissingOnRenderProcessGone 警告。WeiboClient 已实现该回调，javap 确认编译结果调用 recover 并返回 true，未模拟渲染器被系统杀死|

可单独在测试模拟器执行 `./gradlew :app:connectedDebugAndroidTest`。其中访客检查需要联网和支持多配置的 WebView。真机交互验收后又完善了异常恢复、数据备份限制和快捷入口，最终调试包已覆盖安装，未在最后一次覆盖后重新执行完整的手工登录流程。

## 本阶段范围

首页、账号管理与分组为原生界面。登录、消息、搜索、发帖、转发、评论及详情入口使用微博网页，点赞图标进入详情，无自动点赞。没有验证发帖等写操作。未逐项复刻原版 VIP 标识、完整表情、分组编辑、视频播放和全部动画。尚未用第二个真实账号验证切换，也未长期观察账号过期。
