# 03 · 网络请求、模型与错误边界

## 从业务方法到 HTTP

```text
WeiboWebAuthorizeActivity / rf
  → 组装业务 Map
  → gA.O0000O0o() 返回 jA 代理
  → jA 带注解的接口方法返回 Nla<T>
  → Tta 客户端与 mA、oA 拦截器
  → 响应转换、业务映射、回调或错误分流
```

根据 Builder、方法注解、拦截器和订阅接口，结构与 Retrofit、OkHttp、RxJava 相符。库名属于结构识别，未确认原始依赖版本。以下为实际 DEX 名，不能用相似拼写替代。

|职责|证据|调用关系|
|---|---|---|
|业务接口工厂|`gA.O0000O0o() 1[658010]`|先查静态 O00000o0。初始化 bCa$O000000o，基址 `https://api.weibo.cn/2/`，装配 DA、由 FB 实例构造的 rA、nCa 和 Tta，生成 jA 后再经 gA.O000000o(Object,Class) 包装并缓存|
|其他服务|`1[658164]`、`1[658460]`|另有 `api.weibo.com/2/` 构造逻辑。仅凭相同路径名不能合并不同服务|
|客户端|`gA.O00000oo() 1[657ebc]`|通过 Uz 建 Builder，设置协议列表并依次添加 mA、oA，构造并缓存 Tta。客户端与接口代理各有缓存|
|方法解析|`cCa.O000000o 2[25ca7c]`|wCa 分支对应 GET，FCa 对应 POST。jA 还存在同名重载，用方法编号、参数和注解路径共同定位|
|请求处理|`mA.O000000o 1[678a30]`|处理请求上下文和头字段，可见 User-Agent、X-Log-Uid、X-Sessionid 等名称。字段出现不代表每条请求都会携带|
|响应处理|`oA 1[6eb6ac]/[6eb748]`|构造时有登录、未读数等路径集合。方法中检查 JSON、errno、20062 和 exception_key，存在响应体重建、关闭与再次交给链执行的分支。尚未证明这些分支对所有接口通用|

## 重点接口与实际调用者

编号为 classes.dex 的方法索引。表中响应省略 Nla 外层。注解声明只能证实客户端意图。

|编号与方法|请求|响应|调用点|
|---|---|---|---|
|42209 O00000o(Map,Map)|POST account/login|oo0Oooo0|授权页 1[54bca0]+0091、短信页 1[54b69c]+0105，Lf 也有调用|
|42213 O00000o0(Map,Map)|POST account/login_sendcode|oo0o00O0|授权页 1[54bec8]+007f|
|42235 O0000o(Map,Map)|POST account/login_smsverify|oo0o00O0|安全验证页 1[54af70]+0089|
|42247 O0000oOo(Map)|GET statuses/friends/timeline|oo0oOoOO|rf 2[38f90c]+001c|
|42286 O000o0O0(Map)|GET statuses/unread_friends_timeline|oo0oOoOO|rf 同方法 +0079|
|42299 O000oOOO(Map)|GET groups/timeline|oo0oOoOO|rf 同方法 +0043、+006c|

## 三层数据模型

- 登录响应 `oo0Oooo0` 的字段注解含 user、uid、sut、gsid、cookie、expire、oauth2.0。yd 和 sd 各自打包结果。`Cd` 是统一处理器读取的会话中间对象，`oo0O00o` 是 UserDao 操作的用户实体。响应 expire、Bundle 的 expires_in 和数据库 EXPIRES_IN 要分别核对单位。
- 时间线 `oo0oOoOO` 含 statuses、previous_cursor、next_cursor、since_id、max_id、total_number、interval、has_unread、trends、ad、advertises 等字段。`O00000oO 1[7a9784]` 对 statuses 做延迟转换并保留列表。`O00000oo 1[7a97b4]` 返回 trends。
- `Lf.O000000o(oo0oOoOO) 1[378130]` 建立 `oo00o00`，把 `oo00OoO0.O000000o` 的转换结果放入列表，另有 trends 转 PM 的分支。列表项 `oo00O` 的字段注解包括 id、timestamp、oriId、content、longText、userInfo、retweetedStatus。将原始响应与展示对象分开，便于后续复用详情和转发内容。

## 错误分流

1. `pA` 继承 RuntimeException。`2[36c854]` 对一组业务码做判断，`2[36c974]` 还涉及接口路径。`zA.<clinit> 2[3efc8c]` 含 invalid_access_token、授权已失效、重新授权等文本。不能只根据文案推断会自动刷新。
2. 授权界面 `yd.onError` 与短信 `sd.onError 2[3a507c]` 各自处理状态。后者有 -200 分支。具体挑战页由返回内容决定，当前服务端是否返回这些码未知。
3. `qf.apply 2[380fc4]` 调用 `o0o0OoO.O00000Oo(Throwable) 1[6d3450]`。分类器识别 UnknownHostException、TimeoutException、SocketTimeoutException、SocketException、SSLHandshakeException。只有分类命中、两个控制位都为真且本地列表非空时才包装为成功流，否则抛出带原异常的 Exception。可见离线显示旧数据的路径。
4. `pf 2[3714a0]/[3714d8]` 将结果或错误分派给 Re。UI 需要同时表示“还保留着哪些数据”和“本次刷新是否成功”。重写时应给缓存数据附来源及时间，避免过期凭据被误判为网络故障。对写操作没有找到统一安全重试的证据。

[完整接口索引](05-api.md)覆盖该 jA 的 GET 和 POST 注解。动态 URL、WebView、其他 SDK 和原生网络调用不在这个计数内。
