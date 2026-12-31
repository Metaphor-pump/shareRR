# 14 · 搜索与热搜

## Share 3.9.6 调用关系

以下定位沿用 [DEX 记号](01-architecture.md)。静态分析基于本地 APK，界面依据原版深色主题的搜索首页。未读取原版的历史词或账号存储。

|场景|入口与实现依据|
|---|---|
|搜索首页|`module.search.SearchActivity.onCreate` 1[549df8] 绑定 SearchView、EditText、搜索监听 bb 和结果区。1[549944] 解析 keywords、searchhint、disable_sug、disable_history、type、auto_search、profile_uid 等入口参数。`db.run` 1[64c2d0] 建立首页 Sa 或联想 lb。|
|历史记录|`yb` 2[3e8bb0] 从 SharedPreferences 的 search_history 恢复数组并限制为 8 条。2[3e8c88] 拒绝空串，移除同名词，插到索引 0，再丢弃超限的尾项。2[3e8c50] 按位置移除，2[3e8cf0] 序列化回写。|
|展开和删除|`Sa.O00OoO0` 1[46121c] 先画两行和「展开全部搜索历史」。`Sa.onClick` 1[461348] 分发重搜、单项删除、展开、清除全部与进入热搜。`onSearchHistoryUpdate` 1[46153c] 响应 Na 更新。|
|热门搜索|`Sa` 1[460f90] 设置两列 GridLayoutManager 并读取 hide_hot_search。1[461190] 取前 8 项。`Ra` 1[45e338] 点击后交给 SearchActivity 的 URI 入口。`HotSearchActivity.onCreate` 1[549274] 以实时热搜容器打开完整榜单。|
|热搜缓存|`Ya.O00000o0` 1[47e178] 构造 realtimehot 容器。`Wa.apply` 1[4780b8] 读缓存、检查屏蔽开关或调用 jA.O00oOooO 的 page 接口。`Va.accept` 1[473a78] → `xb` 2[3e122c] 保存列表和时间。2[3e1264] 以 0x2bf20 即 180000 ms 比较缓存时间。|
|输入联想|`eb.afterTextChanged` 1[651770] → `lb.O00000oO` 1[6762dc] 取消旧回调，再按分支立即或延迟 300 ms 派发。`kb.run` 1[66ef4c] → `pb.O00000Oo` 2[3709b0] → `nb.apply` 1[67dbd4] → jA.O000oooo。2[3708e8] 组装 page_id、count。|
|提交搜索|`bb` 1[4cc50c] → `SearchActivity.O000000o` 1[549690]。重搜取 lastChannelName，组装 SearchFragment 并通知历史更新。1[549830] 处理带 q 的 URI。`ooO0OO00` 1[7b29dc] 组合 100303、type、q、t，1[7b365c] 接收 page、count、offset_position。|
|频道与筛选|`ooO0OO00` 1[7b3464] 传 cardList、keywordId 和上次频道给 CardListTabFragment。`ooO0OOOo` 1[7b48b0] 处理 channels，1[7b4570] 构建对应页面。`jK` 2[3301a0] 解析 name、containerid、sub_channel_list、sub_tags、filter_group_info 与 filter_group。IK 2[1dc7cc] 取搜索配置，dK 2[307e40] 取筛选项名称和目标容器。|

相关原版接口见 [服务索引](05-api.md) 42236、42270、42316 和 42339。原版结果频道来自响应，不能把某一次返回的标签当成所有账号的固定菜单。

## 真机布局

1200 × 2608、密度 3。状态栏下工具区高 56 dp，输入区域从 x=24 到 1176、y=156 到 288，高 44 dp，左箭头区宽 44 dp。占位词「搜索用户和微博」。历史区从 y=312 起，每行 56 dp，左右分别是时钟和移除图标，文字从 x=168 起。两行以下是居中的展开按钮。原版首页本次只显示历史，热搜取自独立的 APK 分支。

原版夜间黑主题的搜索结果页中，顶栏和频道栏为 `#212121`，搜索框为 `#181818`，框内图标为 `#888888`。频道标签宽 72 dp、高 48 dp，选中文字和通栏下划线为 `#FAFAFA`，未选中文字为 `#777777`。下划线高 2 dp。ShareRR 保留无阴影的搜索框，夜间蓝和 A 屏黑使用各自的主题底色。

原版历史词布局 `jo.xml` 使用 15 sp，历史操作行 `g6.xml` 使用 14 sp。ShareRR 搜索框、历史词和热门搜索标题使用 15 sp，历史操作、热搜词、联想词和频道标签使用 14 sp，字号跟随系统缩放。

原版卡片解析 `rG` 2[38b1f4] 读取 `pic` 和 `icon`。布局 `c6.xml` 的左图与文字间距为 12 dp，绑定时 `Xp` 1[47b890]、1[47bb00] 按 24 dp 居中适配排名图，1[47bc78] 处理右侧图标。ShareRR 缓存这两个图片地址，排名图缺失或加载失败时使用本地数字或置顶箭头。

热搜榜和上升热点按可用高度分配 14 行，常规行高在 44–48 dp 之间。分隔线在行内绘制，长标题可换行。屏幕较矮或字体较大时，优先保证文字完整和点击区域。

## 移动站数据对照

核对了公开的[搜索和联想脚本](https://h5.sinaimg.cn/m/weibo-lite/js/search.fb27c56b.js)、[容器分页脚本](https://h5.sinaimg.cn/m/weibo-lite/js/page.2384b881.js)和临时访客浏览器中的公开样本。ShareRR 继续使用应用内当前账号的微博移动站会话。

- `/api/search/suggest?keyword=…` 返回 users 和 suggestion，联想词位于 suggestion[i].suggestion。
- `/api/container/getIndex` 的实时榜单容器为 `106003type=25&t=3&disable_hot=1&filter_type=realtimehot`。首组含置顶和排名项，第二组为上升热点。desc 是标题，desc_extr 是热度或说明。简版容器 106003type=1 的 17 类卡片另含 group 和 title_sub。
- 搜索使用 `100103type=频道&q=关键词`，page_type 为 searchall。cardlistInfo.cardlist_head_cards 的 channel_list 给出移动站频道。综合 1、实时 61、用户 3、图片 63、视频 64、关注 62、热门 60、话题 38。首屏实测综合和实时均有 type 9 微博，用户频道为 type 10，话题为 type 8，type 11 是嵌套组，综合还会出现 users。
- cardlistInfo.page 和 since_id 是服务端返回的后续请求参数。翻页不能根据当前屏展示的微博数计算页码。接口随站点变化，按账号和关键词可能出现限流、验证、空结果或不同频道。

## ShareRR 0.6.0 实现

|文件|职责|
|---|---|
|[HomeModel](../app/src/main/java/dev/sharerr/HomeModel.kt)、[MainActivity](../app/src/main/java/dev/sharerr/MainActivity.kt)|首页放大镜打开搜索目的页。详情、个人主页、网页和播放器继续使用现有导航。退出账号时删除相应搜索存储。|
|[SearchData](../app/src/main/java/dev/sharerr/SearchData.kt)|编码关键词和游标，解析用户、微博、话题和热搜。按类型及 ID 去重，识别服务端频道顺序并限定到支持的频道。|
|[WeiboWeb](../app/src/main/java/dev/sharerr/WeiboWeb.kt)|使用当前账号的隔离浏览器配置读取移动站。搜索使用独立的请求实例，关注频道会额外核对账号。|
|[SearchModel](../app/src/main/java/dev/sharerr/SearchModel.kt)|三个页面状态、300 ms 联想、历史和热搜存储、分页、取消旧查询和忽略迟到结果。每个频道有独立列表、滚动位置和筛选条件。|
|[SearchScreen](../app/src/main/java/dev/sharerr/SearchScreen.kt)|搜索框、两条历史摘要、移除和清空、两列热门词、实时热搜榜和上升热点、联想用户及关键词。|
|[SearchResults](../app/src/main/java/dev/sharerr/SearchResults.kt)|横滑频道、筛选面板、下拉刷新、预加载和手动翻页。复用现有微博卡片、头像转场、九宫格、预览和播放。|
|[SettingsScreen](../app/src/main/java/dev/sharerr/SettingsScreen.kt)|基本设置中的搜索选项。记录历史、输入联想、隐藏热门搜索、对热搜应用屏蔽词。|

### 数据边界与交互

- 输入阶段可向微博请求联想。关闭「搜索联想」后仅显示匹配的本地历史及直接搜索入口。提交时才写入历史，单条删除使用右侧叉号，清空全部需要确认。关闭历史开关停止新增，已有记录可手动清除。
- 搜索历史与热搜缓存按 UID 存放在 ShareRR 私有目录，未导入原版记录。热搜缓存有效期 3 分钟，过期刷新失败会标明展示的是上次结果。完整榜单独立保留滚动位置。
- 移动站提供综合、实时、用户、图片、视频、关注、热门和话题频道。搜索结果卡片的关键词高亮使用当前主题色。用户行直达个人主页。话题结果转入相应关键词的综合搜索。
- 原版支持服务端动态筛选组，本次公开样本里这类字段为空。ShareRR 的原创、转发、含图、含视频、时间范围、认证状态、已关注和按最新或热度排序在本地执行。范围是当前频道已加载的结果，继续翻页后重新筛选。热度排序使用点赞、评论、转发数之和。其他服务端频道和原版所有动态菜单未逐项复刻。

## 验收

- 本地 [SearchTest](../app/src/test/java/dev/sharerr/SearchTest.kt) 新增 8 项，包含混合卡片、嵌套参数、重复游标、缓存边界、筛选、历史开关、快速换词与异常响应。全项目 41 项单元测试通过。
- Android 37 只读模拟器中 [搜索交互测试](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 使用隔离样本，检查历史展开与删除、榜单切换、分页、筛选、用户主页与正文返回、混合大小写 Android 输入和联想。13 项设备测试全部通过。
- 真机覆盖安装 0.6.0，versionCode 6，包名 dev.sharerr，安装包 SHA-256 与本地调试包一致。已验证热搜榜和上升热点、用户联想、综合结果、原创筛选与清除、用户及实时结果。删除本次新增的本地测试词，已回到时间线。
- 真机 ADB 输入 Android 时只提交到输入框首字母 A，改用 ANDROID 后完整提交成功。混合大小写在模拟器连续按键测试通过，真机软键盘手工输入未验证。原版仅核对了搜索首页的布局，其他页面依据静态分析与移动站数据重新实现。
- Android Lint 0 错误，1 条既有 WebViewClient 提示。文档链接、DEX 偏移与接口索引通过 scripts/check.py。
