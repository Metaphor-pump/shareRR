# 04 · 首页时间线

## 页面与加载器

```text
StatusActivity.O000000o(int, Ve)  选组
  → Te.O000000o(Ve, boolean, boolean)  构造列表页
  → Te.O000000o(View, Bundle)  绑定 rf
  ├─ rf.O00000oO() → gf.call → 本地列表 → hf → Re
  └─ Te 多个加载入口 → rf.O000000o(sf)
       → if.apply → rf.O00000Oo(String, boolean) → jA
       → Df / of → Lf → oo00o00
       → jf / qf / pf → Re → Te
```

图中 `if`、`of` 均为 DEX 类名。缓存读取和网络加载是不同入口，图不承诺每次启动都先读缓存再发请求。

- `StatusActivity.O000000o(int,Ve) 1[54cdec]` 写 GroupListSelectPosition，调用 oooOoO 保存旧位置，通过 Te 工厂和 O00oOooO 配置列表。首次选未读时有提示，说明该组可能包含未关注用户，顺序也可能不按时间。`O000oooo 1[54e538]` 有重建列表的路径。
- `Te.O000000o 1[4687e0]` 创建包含 statusGroup、isRestore、showLoading、uid、name 的 Bundle，`1[469160]` 读取。`1[4689a0]` 创建 rf(Re,Oz,Ve,int)，设置目标用户字段，读取 statusToken、statuses，有直接交付已有数据和调用 rf.O00000oO 的分支。`Dd 1[3546c0]` 也操作 statuses 与 statusToken。这个页面状态标志应与授权 token 区分。
- `Te` 继承 Jd 并实现 Re。`1[468fd4]、[4690d8]、[469260]、[469420]` 都调用 rf.O000000o(sf)。`2[38f584]` 通知视图开始加载，清理暂存对象，比较 sf.O000000o 是否为 1，再按 Ve.O000000o 的 tf 类型分发。sf 还携带游标字符串及旧列表项等上下文。

## 路由与游标

枚举来自 `tf.<clinit> 2[3b7194]`。下表只对应进入 `rf.O00000Oo(String,Z) 2[38f90c]` 的请求。上层还处理评论、提及、个人主页等类型。

|tf 序号|分支|路径及差异|
|---|---|---|
|1 UNREAD|+0071|statuses/unread_friends_timeline，单独处理 since_id 和 max_id|
|3 BILATERAL|+0056|用当前 UID 格式化分组标识后调用 groups/timeline|
|10 GROUP_LIST|+0029|groups/timeline。当布尔参数为 true 且 Ve.O00000Oo 为 true 时删除 since_id 和 max_id 两个键|
|其余进入该方法的类型|+0014|statuses/friends/timeline，随后进入 Lf.O0000o0 提供的转换|

`rf.O000000o(String,String,Z,Z) 2[38f024]` 先建 HashMap 并调用 UB.O00000Oo(Map)。设第一个字符串为空时归一化为 C = 空字符串，否则 C 为传入值。下表列出组装后、上层删除前的值。两个布尔量按形参顺序称 B1、B2，避免把所有入口强行解释为同一手势。

|类型|B1|B2|since_id|max_id|
|---|---|---|---|---|
|UNREAD|true|任意|C|该分支未显式写入|
|UNREAD|false|任意|C|C|
|其他|true|true|C|0|
|其他|true|false|0|0|
|其他|false|任意|0|C|

未读加载时的 since_id 来自 +000f 的预写入。普通列表的 0 是字符串。page 在此方法设为 1，count 从 rf.O0000O0o 取，另有 base_app、trim_user、uid、screen_name、list_id、feature、trim_page_recom 等条件字段。不能按普通页码递增模型重写。`2[38f1ec]` `(String,Z)` 重载将第二个字符串设为 null，B2 设为 false。`2[38f20c]` 的 `(String,Z,Z)` 则保留两项开关。

## 转换和去重

1. `if.apply 1[6671ac]` 进入路由。`Lf.O0000o0 1[37aba0]` 缓存 Kf。`Kf.apply 1[3731b0]` 对响应内的字符串列表和状态列表逐项比较，匹配后删除。这是转换前过滤。
2. `rf.O000000o(Z,sf) 2[38efe8]` 在 false 时复用 Df，true 时创建携带 sf 的 of。`Df.apply 1[354b50]` 和 `of.apply 1[78839c]` 都调用 Lf 转换，后者还可进入 `rf.O000000o(oo00o00,sf) 2[38f228]`，其中有旧项判断、补充结果和 remove/addAll 操作。
3. `pf` 经 Re 回到 Te。`Te.O00000Oo(oo00o00,Throwable) 1[468d08]` 遍历时检查特殊项、比较时间戳和 equals。+0078 至 +008e 比较边界项的 O000O00o()，相等时 remove。`1[790550]` 读取注解为 id 的字段，`1[790ae8]` 读取 timestamp。`oo00O.equals 1[7911a4]` 还存在日期字段比较。证据支持局部边界处理，不能据此保证跨任意页全局唯一。
4. `Te.O000000o(Z,oo00o00) 1[468cb4]` 是另一结果入口。网络失败时 qf 在特定条件下取缓存，详见[网络错误分流](03-network.md)。

## 缓存与位置

|步骤|对应实现|
|---|---|
|是否缓存|`rf.O00000o 2[38fa34]` 排除 STATUS_AT_ME、HOME_INDEX。HOMEPAGE 还检查目标 UID 与当前账号|
|缓存键|`rf.O00000o0 2[38fa80]` 对比缓存的 UID 与当前 UID，必要时拼接 `Status`、当前 UID、斜线、两个目标字段和 Ve 对象。未把 Ve.toString 假设成固定 GID|
|写入|`rf.O000000o(List) 2[38f538]` 创建 oo0OoO。`run 1[7a308c]` 按最多 2,000 项、每片 200 项计算，循环 10 个槽。首片用原键，后续加 [2] 至 [10]。对超出当前片数的槽另走空值写入路径|
|存储|`oo0OOoOO 1[7a08d8]/[7a092c]` 经 ShareJsonDao 操作 SHARE_JSON(MODEL,JSON)。首页缓存与浏览历史表用途不同|
|读取|`rf.O000000o(rf) 2[38eeb0]` 按键分片读取，最多十片，合并 ArrayList。gf.call 从本地入口调用，qf.apply 从异常路径调用|
|离开|`StatusActivity.onPause 1[54fb90]`、选组及重建调用 `oooOoO 1[55054c]`。保存 lastTabPosition、lastStatusPosition、lastStatusOffset 或对应的 Other 键|
|返回|`Te.O000000o(oo00o00,Throwable) 1[468bcc]` 读取 lastStatusPosition/Offset 或 lastStatusOtherPosition/Offset。尚无充分证据表示每个 GID 都独立持久化一套位置|

`StatusActivity.O00000o(int) 1[54d6e0]` 的提示描述首次重复点击回顶部，再次点击回原位置，双击标题刷新，阅读设置还能改变重复点击行为。提示可作为交互验收参考，动画曲线和双击时间窗仍需测量。

## 重写时的离线验收

|输入场景|建议断言|
|---|---|
|首屏空、单页、下页首条等于已有尾条|不崩溃，重叠项只显示一次，后续游标可推进|
|UNREAD 顺序非时间序，相同时间不同 ID|保留服务端顺序，不按时间误删|
|分组重置开关组合|区分键缺失、空字符串和字符串 0|
|缓存条数 0、199、200、201、2000、2001，随后缩到 1|验证分片边界、超限行为与旧分片清理|
|断网有缓存、断网无缓存、授权明确失效|分别展示旧数据和状态、可重试错误、重新授权入口|
|账号 A 切 B 后 A 的请求才返回|旧响应不能覆盖 B 的列表或阅读位置|
|切组、切主题、进详情再返回、进程重启|校验位置和像素偏移。建议额外保存锚点 ID，应对顶部插入新微博|
