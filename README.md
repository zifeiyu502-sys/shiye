# 拾页 1.0.0

原生 Android / Java 8 项目，包名 cn.leafloop.app，最低 API 26，目标 API 35。仅支持中文界面的小红书安卓客户端 com.xingin.xhs 的推荐双列流。第一步请阅读随 APK 提供的中文使用说明。

## 构建

- 在 Windows 上，设置 JAVA_HOME 指向 JDK 17，ANDROID_HOME 指向已安装 Android 35 平台及 Build Tools 35.0.0 的 SDK。用 PowerShell 运行 `./build-local.ps1`。如版本目录不同，可传 `-BuildTools 35.0.1`。生成的个人签名 APK 在 `local-output/Shiye-local.apk`。编译过程不依赖第三方库。
- 也可以用 Android Studio 打开根目录，使用 JDK 17、Gradle 8.9 与 Android Gradle Plugin 8.7.3。如使用已安装的 Gradle，可执行 `gradle :app:assembleDebug`。本归档不含 Gradle 分发包。
- 首次执行 PowerShell 脚本会将新的本地签名材料写入 local-output 下的 sign.p12 与 sign.pass。请妥善保管并避免提交或共享。自行签名的版本无法直接覆盖随附 APK。卸载会清除应用数据。

## 核心文件

- MainActivity、Screen 和 Art 管理任务、模型设置、操作记录和原生矢量绘制。
- Plan 在每次开始时固定参数。RunState 只保存最近任务的计数和操作描述。
- FeedService 在主线程驱动前台页面循环，后台调用 AI。仅在用户主动启动并且目标应用位于前台时工作；锁屏、切出目标应用、权限弹窗、验证或频率限制会停止，由用户手动处理。UiProbe 识别小红书控件，具体文本和布局随版本变化。
- Vault 使用 Android Keystore 提供的 AES/GCM 密钥，用接口地址作为附加认证数据。AiClient 实现 HTTPS Chat Completions 请求与文本筛选，默认 DeepSeek，项目内无可用的服务密钥。生成评论时，标题和正文片段会发送至用户配置的模型服务；开始前显示该服务域名。运行记录的「评请求」不代表成功发布。

## 离线测试

测试源码放在 tests 目录，未打包进 APK。运行独立测试时，使用 Java 17 与 UTF-8 源码编码，以根目录为工作目录。测试不需要任何真实账号。

```powershell
$src = "app/src/main/java/cn/leafloop/app"
javac -encoding UTF-8 -d check "$src/UiProbe.java" "$src/RunSafety.java" tests/ProbeFixture.java tests/RunSafetyFixture.java
java -cp check cn.leafloop.app.ProbeFixture
java -cp check cn.leafloop.app.RunSafetyFixture
```

AiClientTest 与 AiClient 一起编译，编译和运行类路径均加入 com.vaadin.external.google:android-json:0.0.20131108.vaadin1，再运行 cn.leafloop.app.AiClientTest。它只在独立 JVM 中创建模拟的 HTTPS 请求。

GitHub Actions 先运行上面两套纯 Java 离线测试，再构建 Android Debug APK。tests 中的 Robolectric 样例不是当前 CI 的通过项，其中 TestFlow 还依赖旧任务参数和旧交互流程，不能据此判断当前版本已通过端到端测试。未在真机或真实账号下测试。
