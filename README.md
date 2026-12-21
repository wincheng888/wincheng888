# 4D 开奖成绩

Android 应用，只展示已经公布的 4D 开奖号码。不售票、不投注、不兑奖、不预测号码。

可安装的测试包：`dist/4d-results.apk`

## 安装

1. 把 `dist/4d-results.apk` 传到 Android 手机。
2. 允许安装未知来源应用。
3. 打开应用。首次需要联网，读取 Magnum、Da Ma Cai、Singapore Pools 的公开成绩。
4. Sports Toto 官网目前会拒绝自动读取。应用只在两个公开来源的号码一致时显示多多成绩，并提示再以官方网站核对。

最终成绩以营运商官方公布为准。本应用与各营运商无隶属关系。

上架 Google Play 时请提交 Android App Bundle，不要直接上传这个测试 APK：

```bash
./gradlew :app:bundleRelease
```

实施方案见 [4D开奖应用方案.md](./4D开奖应用方案.md)。
