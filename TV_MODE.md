# 电视模式说明

1. 打包前用口令生成账号密文（开发机）：
   调用 TvAccountCrypto.seal(pass, name, apw) 得到 JSON，写入 app/src/main/assets/tv_account.b64
   或在电视设置页「导入账号密文」。
2. 内置账号须事先在手机端注册并设好账号密码；电视不做注册。
3. 电视入口：LEANBACK_LAUNCHER → TvActivity。

## tv2 修改说明（versionCode 62 / -tv2）
1. 补回 MainActivity.kt、RemoteLogout.kt 与根目录 settings.gradle.kts / build.gradle.kts / gradle.properties（原样取自 call 版）。
2. TvCallActivity 心跳重写：去掉非局部 return，加 ended 标记，挂断后不再排心跳；401/网络错误不当作通话结束。
3. 登录页增加「导入账号密文」；导入的密文优先于打包内置的；tools/make_tv_account.py 生成同格式密文；assets 为空时构建给出警告。
4. 口令随会话一起加密保存；新增 TvAuth 统一登录维护（401 重登、403 login 补验、失效后停止重试并提示、每分钟最多一次）。
5. 来电：同一 call id 只弹一次（dismissedCallId）、singleTop、对方取消时来电页自动关闭；铃声由服务统一播放。
6. 来电同时发全屏通知作备用；设置页显示通知 / 悬浮窗 / 全屏通知状态并可跳转授权；首次进主页引导一次。
7. TvSyncService 前台服务类型改为 specialUse（加权限与 PROPERTY_SPECIAL_USE_FGS_SUBTYPE）。
8. 通话页先处理麦克风/摄像头权限再加载；语音只要麦克风；无摄像头提示降级；WebView 只对同源页面授予已获系统授权的资源。
另：context 注册的接收器在 Android 13+ 必须声明 RECEIVER_NOT_EXPORTED，否则 targetSdk 34 会抛异常（原主页注册被 try 吞掉，导致好友变更刷新失效），已统一改用 TvUi.registerLocal。
未编译、未真机测试。

## 编译时自动生成账号密文（推荐）
1. 复制 `tv_account.properties.example` 为 `tv_account.properties`，填 `name`（账号名）、`apw`（账号密码）、`pass`（口令）。
   - 放工程根目录可以；更推荐放到 `<用户目录>/.phoneshare/tv_account.properties`（在工程目录之外，打包 / 上传工程时不会带上）。
2. 正常编译。`genTvAccount` 任务会在 preBuild 阶段自动生成 `app/src/main/assets/tv_account.b64`（只含密文）；明文文件不在 assets 里，不会进 APK。
3. 找不到 `tv_account.properties` 时什么都不做，保留现有的 `tv_account.b64`。
4. `pass` 就是**聊天的登录口令**，必须和服务器的登录口令一致：电视登录时输入的是它，它既用来解开密文，也作为登录口令发给服务器。服务器的登录口令改了，这里的 `pass` 也要改并重新编译。账号名、密码、口令建议只用 ASCII。
   - 安全上的含义：密文的强度就是这个登录口令的强度，APK 被拿走后，别人可以离线猜它，猜中就同时拿到密文里的账号密码和服务器登录口令。
5. 真实的 `tv_account.properties` 已加入 `.gitignore`；不要提交、不要发给别人，也不要连同工程压缩包上传。

## 登录页的两种用法
- **只输入口令**：用内置账号（来自 `tv_account.b64`，或登录页导入的密文）。口令要和服务器的登录口令一致。
- **再填账号名和账号密码**：用指定的账号登录，不需要密文。两项要一起填，只填一项会提示。口令仍然是服务器的登录口令。
- 手填的账号名如果在服务器上不存在，服务器会按聊天的规则新建这个账号（电视端没有单独拦截）。
- 登录成功后，账号、账号密码和口令会一起加密保存在本机（Keystore），之后自动重登沿用这套。

