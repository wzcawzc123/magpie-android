# 发布说明

本文件曾经是一份累积的更新日志（最后一版停在 1.8.36）。**现在不再维护** ——
从 1.8.180 起，每次发版的完整说明都写在 GitHub Release 页面上，那里有
分版本的时间线、附件和校验值，比在这里累积更清楚。

## 去哪看

- **最新版说明**：https://github.com/yqing004-boop/magpie-android/releases/latest
- **所有历史版本**：https://github.com/yqing004-boop/magpie-android/releases
- **App 内看本版改了什么**：升级后会自动弹一次「本版更新」，随时可以在
  ⋮ → 设置 → 关于 → 本版更新 里重看。

## 发布流程（维护者）

```sh
# 1. 改版本号并构建三包
ANDROID_SDK=/root/android-sdk VERSION_NAME=X.Y.Z sh scripts/build-apk-local.sh
ANDROID_SDK=/root/android-sdk VERSION_NAME=X.Y.Z BUNDLE_BUN=1 sh scripts/build-apk-local.sh
ANDROID_SDK=/root/android-sdk VERSION_NAME=X.Y.Z SKIP_KERNEL=1 sh scripts/build-apk-local.sh

# 2. 核对三个包的变体自检（脚本会断言内核位置，错了直接退出码 1）
#    ✓ 完整版：assets=True  lib=False bun=False
#    ✓ 内置 bun 版：assets=False lib=True  bun=True
#    ✓ 轻量包：assets=False lib=False bun=False

# 3. 提交并推送（每版出包前 commit，正式发版才 push 到公开仓库）
git add -A && git commit
git tag -a vX.Y.Z -m "X.Y.Z"
git push origin HEAD:main --tags

# 4. 建 Release，三个资产名必须是 magpie-android-X.Y.Z[-bun|-shell].apk
gh release create vX.Y.Z --title "Magpie for Android X.Y.Z（一句话摘要）" \
  --notes-file notes.md \
  magpie-android-X.Y.Z.apk magpie-android-X.Y.Z-bun.apk magpie-android-X.Y.Z-shell.apk
```

**Release 正文不要写 `# 标题`**：网页端会把 Release 标题和正文的 H1 一起显示，
看起来就是两个标题。正文第一行直接写正文。

## 注意：不要把未发布版本推到公开仓库 main

App 更新检查只认 GitHub Release，但旧版 App（≤1.8.423）仍会读 main 上的
`version.json`。如果先推 main（version.json 变成新版本号）再建 Release，
旧版用户会收到一个还没发布、也没有安装包的更新提示（2026-12 的 1.8.418
就出现了这种情况）。所以：**main 和 tag 必须和 Release 一起发**，不要提前推。

## 发版检查清单

- [ ] 三个包都出了，变体自检全绿
- [ ] 发布成功后删掉本地完整版 / bun 版（只留轻量包）
- [ ] versionCode = major*10000 + minor*1000 + patch
- [ ] 只有内置 bun 版是 targetSdk 34，另外两个是 28
- [ ] 三个包签名一致（发布钥 b7662bc9…c40a），可互相覆盖安装
- [ ] `WhatsNew` 里加了本版的条目
- [ ] Release 正文含：改动说明、三个包怎么选、md5、保活模块链接
- [ ] 文案里不出现「壳」字（用「轻量包」或「App」）
