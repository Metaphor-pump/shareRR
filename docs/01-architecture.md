# 01 · 样本与架构

## 确定分析对象

从手机用 `pm path com.hengye.share` 定位单个 base.apk，保留为根目录 Share.apk，36,118,397 字节。minSdk 21，targetSdk 29。两层包名与版本一致。自带的内层包仅作对照，来源与发布者身份未验证。

|层|Application|SHA-256|
|---|---|---|
|外层|com.minusoneapp.HookApplication|`117039ff56d6130d7e75ba7e43411a470358124f99001476f6cd3a1940f07f6c`|
|assets/Hook_apk|com.hengye.share.module.base.BaseApplication|`fa82c8dff2465d9f84b5f36375e892c4332be1df03b306ae2a02ccab1c4fc7f9`|

外层另带 `assets/App_dex/classes.dex` 与 Hook_so。两层主 DEX 均有可读业务代码。外层两个主 DEX 的类与父类索引有 14,680 行，内层 14,665 行。附加 DEX、原生库、动态替换和签名来源未做完整审计。无法从清单推断运行时究竟采用哪一路实现。

## 调用差异

在选中的 2,415 个有方法体的方法中，2,404 个同签名方法的直接调用序列相同。其余 11 个逐项对照如下，每处内层多一个调用。表中地址指向外层对应方法，比较没有覆盖常量、条件跳转和字段赋值。

|内层多出的调用|外层方法位置|
|---|---|
|NB.O00000Oo|短信页 onCreate 54b94c、授权页读取 Intent 54c118|
|NB.O00000o0|Lf.O0000O0o 37a9c4|
|jz.O00000oO|授权页 54c588、首页选组 54cdec、点标签 54d6e0、发布 54746c、设置 54a320、Lf 378b3c|
|o00OOO.O000000o|购买页 53dfd4、53ec54|

登录和首页都存在差异。下文采用外层静态实现，避免把内层某个调用假定为手机上必然执行的步骤。

## 业务分层

```mermaid
flowchart TD
  A[Launcher aliases] --> B[GuidanceActivity]
  B --> C[StatusActivity]
  C --> D[AccountManageActivity]
  D --> E[ThirdPartyLoginActivity]
  E --> F[WeiboWebAuthorizeActivity]
  E --> G[Gz 当前用户]
  G --> H[app_setting 与 UserDao]
  C --> I[Te 时间线页面]
  I --> J[rf 加载与缓存]
  J --> K[gA / jA 网络接口]
  F --> K
  J --> L[ShareJsonDao]
  J --> M[Re 回调]
  M --> I
```

图中边表示业务依赖，跨回调与异步操作已折叠。清单中的 Launcher 别名指向 GuidanceActivity。其 onCreate `1[53da94]` 构造 StatusActivity 的 Intent 并启动。StatusActivity.onCreate `1[54ef6c]` 涉及隐私提示、抽屉、MainFragment、分组位置和账号检查。`oooO0000.O00Ooo00` 在 `1[7d76bc]` 出现微博、消息、热门标签。首页不是单一的列表 Activity。

|范围|定位与已确认行为|重写边界建议|
|---|---|---|
|界面|StatusActivity、GroupListFragment 标签、MainFragment、AnimatedFloatingActionButton，`1[54d450]` 分派附近、收藏、设置、扫码和草稿|导航壳管理抽屉、标签与返回栈。布局尺寸、手势阈值和动画另做实测|
|账号|AccountManageActivity、module.sso、Gz、UserDao|会话仓库统一发出当前账号变化|
|网络|gA 创建 jA，mA/oA 处理请求与响应，业务错误有 pA|把客户端、接口声明、错误映射分开|
|数据|oo0O000O 取得 DAO 容器 oo0O0000，oxa.onCreate `2[36c074]` 调用建表方法|持久账号、缓存和历史独立迁移|
|时间线|Te 实现 Re，rf 发请求、处理缓存，Ve/tf 表示分组|按用户与分组隔离状态|
|微博详情|StatusDetailActivity 与 StatusDetail2Activity 并存。后者 `1[5519ac]` 读取 status。StatusCommentFloorActivity `1[5508bc]` 和 `1[550aa4]` 处理 statusComment、commentHeader、sortByTime。接口有评论、热门评论与转发列表|独立详情页、评论树、转发分页。两版选择条件尚待核实|
|媒体|GalleryActivity、MediaDispatchActivity、MediaPlayerService。MediaPlayerActivity `1[538578]/[538708]` 写入和读取 statusId、status、url、bundle。包内含 IJK 库|预览、下载缓存与播放生命周期分离，未确认缓存淘汰策略|
|设置|SettingActivity、SettingChildActivity、ThemeListActivity、ThemeCustomActivity。首页 onSettingChange 和 onThemeChange 均有重建 Te 的路径。BlackListDao 含 UID、TYPE、STATE、BLACK_TYPE|主题、阅读偏好与过滤规则分别测试，未确认所有枚举值|

## 数据关系

USER 以自增 _id 为主键。GROUP_LIST 与 GROUP_MEMBER 可按 UID 和 GID 逻辑关联，后者的 TID 可与 FOLLOWER 的目标用户对应。没有在这些 CREATE TABLE 中看到外键约束。STATUS_HISTORY 的 STATUS_ID 有 UNIQUE，不能据此推断首页也依赖它去重。首页缓存另走 SHARE_JSON，MODEL 是主键。完整字段见[建表语句](06-schema.md)。

## 本地复查

在项目根目录执行 `zsh scripts/analyze.zsh`。依赖 Android SDK Build Tools 36.0.0、Python 3 和 unzip。脚本仅处理固定哈希样本，重新生成 05–08。工作目录下 manifest 与 inner.manifest 是清单，*.dex.a 是注解，*.dex.txt 是完整反汇编，methods 是简化检索索引。索引只覆盖有代码且能被 dexdump 识别的方法，接口抽象方法另见 05。

```sh
rg -A 75 '^54a55c:' work/classes.dex.txt
rg -A 100 '^38f90c:' work/classes2.dex.txt
rg -F 'LjA;.O0000oOo:' work/methods
```

建议先用本地虚构数据实现账号切换与首页，再接入获授权的数据源。详情、媒体和设置按上述边界独立验收。

复跑时 dexdump 对两层 classes2.dex 均报告 yca 的 O000000o、O00000Oo 被标注为抽象方法，但所属类没有对应标记。工具正常结束，索引校验通过。该类的运行时行为未核验。
