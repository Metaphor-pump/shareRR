# 02 · 登录与会话

## 启动时的账号判断

`StatusActivity.onCreate 1[54ef6c]+048e` 调用 `Gz.O0000oOO()`。这个名称很容易读反。`1[366644]` 原样返回 `TextUtils.isEmpty(Gz.O0000o0())`，true 表示没有当前 UID。空账号路径启动 AccountManageActivity。另一路检查 `Gz.O0000oOo() 1[366668]`，它判断用户对象的 O0000OoO 字段是否为 null，随后有 `ld.O00000o0()` 补取资料或使用 `Gz.O00000oo()` 的分支。这里没有验证远端是否仍接受会话。

## 从按钮到两种结果回传

```mermaid
sequenceDiagram
  participant A as AccountManageActivity
  participant T as ThirdPartyLoginActivity
  participant W as WeiboWebAuthorizeActivity
  participant S as WeiboSmsVerifyActivity
  participant C as 统一 Bundle 处理器
  participant G as Gz / UserDao
  A->>T: 创建登录 Intent
  T->>W: startActivityForResult，requestCode 3
  alt 普通授权返回
    W-->>T: yd 回调 setResult，携带 Intent
    T->>C: onActivityResult 取 extras
  else 进入短信验证后成功
    S-->>T: sd 经 Qwa 发布登录事件
    T->>C: onLoginComplete 取 Bundle
  end
  C->>C: 解析 Cd，检查有效期
  opt 有效且进入写入分支
    C->>G: 按 UID 和 ParentType 查询、合并账号
    C->>G: 选择当前 UID、保存用户
  end
```

1. `AccountManageActivity.onClick 1[536870]` 有两种 ThirdPartyLoginActivity Intent 工厂调用。页面存在“最多只能登录10个账号”提示，其他入口还存在多账号订阅提示。未证实所有构建及入口始终允许十个账号。
2. `ThirdPartyLoginActivity.O000000o / O00000Oo 1[54ab90]/[54ac2c]` 写 appKey、uid。`onCreate 1[54ae3c]` 构造 ld、进度框和内部处理器，读取 extras，向 Qwa 注册，调用 WeiboWebAuthorizeActivity 的 Intent 工厂。`onDestroy 1[54aed4]` 对应清理。
3. `WeiboWebAuthorizeActivity.onCreate 1[54c648]` 包含手机号或邮箱、密码输入和 wd 监听器。`wd.onClick 2[3d8450]` 校验空输入并分派。界面类名中有 Web，代码也包含原生输入和网络调用。不能只按网页跳转实现。
4. `1[54bca0]` 构造两张 Map，调用 jA 的登录方法，订阅 yd。`yd.O000000o 2[3e8e40]` 把返回值装入 Intent，调用 setResult 后 finish。`yd.onError 2[3e8fc0]` 恢复界面状态，识别 pA 和 -1005、-1007、5、-4078、-4087、-100 等分支。`1[54c240]` 有启动 WeiboSafetyVerifyActivity 的路径。未将每个历史错误码强行对应到一种现行验证方式。
5. 发送验证码入口在 `1[54bec8]`，安全验证页 `1[54af70]` 调用短信校验接口。短信页 `WeiboSmsVerifyActivity.O000oo0O 1[54b69c]` 调用登录接口并订阅 sd。`sd.O000000o 2[3a4f34]+0083` 通过 Qwa 发布 `ThirdPartyLoginActivity$O000000o(Bundle)` 并关闭短信页。旧版帮助文案称不支持直接短信登录，与验证步骤的存在可以同时成立。
6. `onActivityResult 1[54adf0]` 只在请求码 3 且 O000O0oo 尚未置位时处理。结果非 -1 或 Intent 为空则结束，否则取 extras。`onLoginComplete 1[54af08]` 取事件携带的 Bundle。两条路径均进 `ThirdPartyLoginActivity$O00000Oo.O000000o(Bundle)`。已处理标记能阻止普通结果路径重复进入，无法仅凭此断言所有事件都具备幂等性。

## 统一回调的写入顺序

以下偏移均相对 `1[54a55c]`。分支存在跳转，不能把全部步骤视为每次都会执行。

|偏移|可复核行为|
|---|---|
|0007–004d|非空 Bundle 组装 Cd，读取 uid、access_token、expires_in、refresh_token。有效秒数非空且不为字符串 0 时，以当前毫秒数加秒数乘 1000 得出截止时刻|
|0052–0076|置处理标志。Cd 为空、token 为空、截止值为零或者当前时间已达到截止值都会跳至尾部退出分支。这里没有把零当永久有效|
|0078–00d1|取 account、password、userInfo。经 oo0O000O 获取 UserDao，用 Uid 和 ParentType 组合查询|
|00df–0179|有创建 oo0O00o 与复用已有对象两条路径，写入会话字段。可见 Gz 静态当前对象赋值和 O0000O0o(String) 保存 UID|
|01ce–0239|处理 cookie、sut、followDeveloper 及额外用户数据，调用 Gz.O00000Oo(oo0O00o,boolean)|
|023c–02c2|启动后续异步操作，另有按 Uid、ParentType 查询及更新用户资料的分支，或交给 ld.O00000Oo(String,String)|
|02db 附近|无效结果走关闭路径。不能只看页面消失判定成功|

`ThirdPartyLoginActivity.O00000o 1[54ad38]` 另有 Lf → dd → cd → bd 异步链。cd.accept 可进入 Gz 的列表写入。bd.onError 和另一个回调均引用 `O000000o(Throwable) 1[54ace4]`，该方法关闭进度框、提示、调用 `setResult(-1)` 并结束。**这个后处理阶段的 RESULT_OK 不能证明每项同步都成功。**

## 冷启动、切换与退出

|职责|外层方法|行为|
|---|---|---|
|偏好存储|Gz.O0000Ooo `1[3664c0]`|获取 app_setting。O0000O0o(String) `366294` 写 uid，O0000o0O() `36654c` 读 uid|
|读取当前对象|Gz.O00000oO() `1[3660e0]`|优先静态 O000000o。为空时读偏好 UID，调用同名 String 重载 `366190` 按 UID 查 USER，取首条|
|回退|同上 +0010–004d|查不到指定账号时进行限制为 1 条的查询，若仍无记录则构造空账号并填空字符串。没有看到该回退按最近登录时间排序|
|写用户|Gz.O00000Oo(user,Z) `1[365ed8]`|按 UID 再查，已有记录时复用 _id，交 hxa.O0000OOo 写入。条件满足时向 Handler 投递 Fz，Fz.run `35ea74` 重新检查用户再更新引用|
|切号|AccountManageActivity.finish `1[5367c0]` → Gz.O000000o(user) `365748`|选择路径写 UID，替换当前对象，执行关联初始化。只有内存变化而偏好未更新会导致重启回到旧账号|
|退出|AccountManageActivity.O000000o `1[53663c]`|涉及 Gz 的当前对象、Ol 引用、UID 和 UserDao。未确认退出时清理全部媒体和 JSON 缓存|

USER 有 TOKEN、REFRESH_TOKEN、EXPIRES_IN、COOKIE 等列，也有 ACCOUNT、PASSWORD 列。列名本身不能证明设备上存有明文。登录回调按 UID 与 ParentType 查，部分保存与恢复仅按 UID，建表语句没有为二者声明联合唯一键。重写前要用同 UID 不同授权记录测试覆盖和选择规则。

## 失效与重写验收

zA 存在授权失效、过期、取消等提示。主 DEX 中看到 refresh_token 读取和数据库列，未确认 Share 主账号存在定时刷新或失败后自动续期闭环。其他 SDK 的同名字符串不算证据。

建议区分无账号、本地已恢复、正在验证、在线可用、需重新授权。网络断开时保留缓存。仅在明确授权拒绝后提示重新授权。新实现使用获授权的登录通道，不持久化用户密码。测试至少覆盖重复回调、取消、过期、UID 指向缺失记录、切号时旧请求晚到、退出最后一个账号后重启。
