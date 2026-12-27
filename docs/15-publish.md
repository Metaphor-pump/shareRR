# 发微博、转发、评论和回复 · ShareRR 0.7.0

四个入口共用全屏编辑页。左上角关闭，右上角保存草稿。下方工具依次是图片、@ 用户、话题、表情和发送。下图来自 API 37 模拟器，作者和话题均为测试数据。

| 表情面板 | 键盘与正文 |
| --- | --- |
| <img src="images/publish-faces.png" width="285" alt="微博表情和底部分类"> | <img src="images/publish-editor.png" width="285" alt="正文中的表情、提及和话题"> |

## 原版 Share 3.9.6 的调用关系

分析对象为本机提供的 `Share.apk`，包名 `com.hengye.share`，版本号 925。下表按 `classes.dex` 的方法偏移定位。布局和文案来自同一包的二进制 XML 与资源表。这里依据静态分析还原，未在手机上逐屏对比编辑页。

| 位置 | 类与方法 | 观察到的行为 |
| --- | --- | --- |
| `1[544b68]` → `1[54746c]` | `StatusPublishActivity.O000000o` → `onCreate` | 通过 Intent 传入 `oo0O00OO`，读取 `statusDraft`。按场景切换标题、引用区、联动勾选项和选图上限。四个标题是「发微博」「转发微博」「发评论」「回复评论」。 |
| `1[545be4]`、`1[545bfc]`、`1[548308]` | `O000Ooo`、`O000OooO`、`onCreateOptionsMenu` | 页面布局为 `res/layout/bc.xml`，菜单为 `res/menu/n.xml`。根据场景调整账号、定时、水印等附加项。 |
| `1[546e8c]` → `1[546bfc]` | `onClick` → `onActivityResult` | 工具栏按控件 ID 分发。用户、话题、可见范围、草稿等结果返回当前编辑器，话题按 `#%s#` 插入。 |
| `1[545cd8]`、`1[5487e4]` | `O000oo0o`、`onSaveInstanceState` | 收集当前编辑状态并在页面重建时使用。 |
| `1[56ce08]` → `1[56ca40]` | `EmoticonPicker.O000000o` 与其分页适配器 | `res/layout/qt.xml` 由分页区和 40 dp 分类栏组成。表情网格按 50 dp 的单元适配列数。 |
| `1[34f7f4]` | `Cx.<clinit>` | 维护方括号文字与表情资源的映射。不同名称可指向同一张图。 |
| `1[56ecf4]`、`1[56ed84]`、`1[56efa4]` | `GridGalleryEditorView.getGridLayoutManager` 和两个 `O000000o` 重载 | 三列网格负责展示已选图片、处理图片点击及选择结果。`onCreate` 中 `0330`、`0382`、`03b2` 附近可见原创 18 张和其他模式 1 张的分支。 |
| `1[544a04]` → `1[462450]` → `1[462a2c]` | `AtUserActivity.O000oo0O` → `Sm.O000000o` → `Sm.O00000Oo` | 构建用户选择页，显示历史提及，支持多选。结果以 `atUser` 返回。 |
| `1[537fd8]`、`1[53801c]`、`1[538108]` | `HotPageActivity.O000Ooo`、`onCreate`、`onOptionsItemSelected` | 布局 `res/layout/b0.xml`，搜索提示为「话题、电影、书、歌曲、地点、股票」。选中的 `hotPage` 交由编辑页插入话题。 |

### 编辑区尺寸

- `StatusEditText` 的 ID 为 `0x7f0a020d`。默认 16 sp，边距 10 dp，提示「说点什么吧……」。引用区为 12 sp，最多三行。
- 可见范围及联动操作行使用 14 sp 文字，内层高 26 dp，上下各 6 dp。
- 底栏高 50 dp。按图片、@、话题、表情、发送顺序，控件 ID 后四位分别是 `00e6`、`010d`、`0133`、`00fc`、`0117`。
- [资源整理脚本](../scripts/editor_assets.py) 读取本地 APK 和 `scripts/analyze.zsh` 生成的 `work/classes.dex.txt`。共整理 237 个文字标记、167 张独立表情图及 1,340 个 Unicode 表情。面板按图片去重，正文保留别名。常规编译直接读取项目内的资源。

## ShareRR 的编辑流程

1. 首页或消息页点「发微博」进入 `HomeModel.writePost`。详情页下方的输入栏、转发图标、评论菜单及楼中楼走 `DetailModel.compose`，传入原微博和所选评论。转发一条评论时会预填引用文字。点评论仍会先弹出操作菜单。
2. [PublishScreen](../app/src/main/java/dev/sharerr/PublishScreen.kt) 在当前页面上方显示编辑器，保留原先的时间线、详情和楼中楼位置。顶栏展示操作名称与当前账号。编辑期间下层页面不接收触摸，屏幕阅读器也只读当前页面。
3. [PublishText](../app/src/main/java/dev/sharerr/PublishText.kt) 使用原生 `EditText`。表情以 `ImageSpan` 显示，保存和发送保留 `[doge]` 这类文本。表情面板的退格键按整张表情或完整字符删除，支持组合 Emoji。可左右切换「最近、微博表情、Emoji、其他表情、浪小花」。
4. [PublishPicker](../app/src/main/java/dev/sharerr/PublishPicker.kt) 接收工具栏动作，也识别键盘输入的 `@` 和起始 `#`。用户候选来自最近提及、当前时间线及评论和在线用户搜索，支持多选。话题页显示最近使用、热词与在线话题搜索。无结果时可直接按昵称或话题文字插入。返回后在光标处插入或替换选区，保留正文其余部分。
5. [PublishPhotos](../app/src/main/java/dev/sharerr/PublishPhotos.kt) 调用系统照片选择器，只读取选中的图片。回到编辑页后可继续添加、移除、长按拖动排序。点缩略图进入全屏预览，可横滑、双击或双指缩放、移到第一张。系统选图页的外观随设备而变。
6. [PublishModel 和 PublishStore](../app/src/main/java/dev/sharerr/PublishModel.kt) 按账号、操作类型、微博 ID 和目标评论 ID 保存一份草稿，包含文字、选图顺序、可见范围和联动勾选状态。右上角可直接保存，带修改退出时可保存、放弃或继续编辑。离开后再次进入相同目标恢复已保存草稿。仅手动存草稿才尝试持久保留图片读取权限。若系统拒绝，会停在编辑页并提示。成功发送或放弃草稿时释放未被其他草稿引用的授权。

## 提交与限制

沿用 [账号会话](09-android.md) 与 [详情互动](10-detail.md) 的请求层。通过微博移动站的[公开编辑页脚本](https://h5.sinaimg.cn/m/weibo-lite/js/composer.b7cc9913.js)核对参数。接口及账号权限会随服务端变化。

| 模式 | 文字上限估算 | 图片上限 | 请求与目标 | 可选项 |
| --- | ---: | ---: | --- | --- |
| 发微博 | 2000 | 9 | `/api/statuses/update` | 公开、好友圈、仅自己可见 |
| 转发微博 | 500 | 1 | `/api/statuses/repost`，原微博 `mid` | 同时评论 |
| 发评论 | 140 | 1 | `/api/comments/create`，原微博 `mid` | 同时转发 |
| 回复评论 | 140 | 1 | `/api/comments/reply`，原微博 `mid` 与所选评论 `cid` | 同时转发 |

- 字数按两个 ASCII 字符约一字，其他码点按一字估算。只有图片时默认使用「分享图片」或「图片评论」。转发留空使用「转发微博」。原创默认公开，好友圈发送 `visible=6`，仅自己可见发送 `visible=1`。联动选项默认关闭，勾选才传 `dualPost=1`。
- 点发送后 [PublishPhoto](../app/src/main/java/dev/sharerr/PublishPhoto.kt) 在后台读取图片。单张输入上限 32 MiB，GIF 在 8 MiB 内直接保留。静图按长边 4096 像素和 800 万像素限制缩小，以质量 90 编码为 JPEG，超过 8 MiB 时改用质量 78。
- [WeiboWeb](../app/src/main/java/dev/sharerr/WeiboWeb.kt) 在对应账号的移动站会话中核对当前用户。图片按顺序提交至 `/api/statuses/uploadPic`，收到有效的 `pic_id` 后才执行下一步。所有图片上传成功才将 ID 按当前顺序拼入 `picId`，与 `content` 一起提交。任意图片失败均保留内容。停留在同一个编辑页再次点发送时，复用已成功的上传结果。发送中阻止重复点击，结果不明时提示先刷新核对，不自动重发。
- 与原版的主要差异是原创按移动站上限选 9 张，图库使用 Android 系统界面。@ 用户没有同步完整关注列表。未加入原版的多账号同时发布、定时发送、水印等扩展菜单。图片评论能否发布取决于账号和服务端。

## 验收记录

- 离线构建完成，46 项 JVM 测试通过。[PublishTest](../app/src/test/java/dev/sharerr/PublishTest.kt) 覆盖四种请求、默认文字、可见性、联动选项、图片数量和字数限制。
- API 37 模拟器运行 28 项回归测试并单独追加 1 项详情页发送测试，全部通过。[DetailDeviceTest](../app/src/androidTest/java/dev/sharerr/DetailDeviceTest.kt) 用测试账号和模拟接口验证表情插入与删除、选区替换、@ 多选、话题、跨账号草稿隔离和「仅自己可见」保存恢复。详情页分别提交模拟转发、评论、根评论回复和子评论回复，核对目标、联动参数及提交次数。
- 选图测试模拟系统选择器返回两张本地生成的图，实际执行预览、移到首张、图片编码和分块。模拟第二张上传失败后无正文请求，重新发送时只补传失败的图片，最终顺序正确。
- Lint 为 0 个错误、1 个既有 WebView 提示，`WeiboClient` 已实现 `onRenderProcessGone`。文档索引、DEX 定位、图片资源及 APK 权限检查通过。
- 手机保留数据覆盖安装 `dev.sharerr` 0.7.0（13），已核对本地与手机 APK 的 SHA-256 一致。没有启动手机上的应用。未在真实账号上验证选图授权、上传、可见范围或发布结果。
