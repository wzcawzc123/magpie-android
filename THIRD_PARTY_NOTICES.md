# 第三方声明

本项目为非官方 Android 移植。仓库 README 和 APK 分发不会改变第三方软件原有版权与许可要求。

- **magpie 核心与内嵌 Web UI**：[yetone/magpie](https://github.com/yetone/magpie)，Copyright (c) 2026 yetone，MIT License。上游许可证全文见 [上游 LICENSE](https://github.com/yetone/magpie/blob/main/LICENSE)。分发其二进制时必须随副本保留相应版权和许可声明。
- **AndroidSVG**：`com.caverock:androidsvg` 1.4，Copyright (c) 2012-2019 Paul LeBeau，**Apache License 2.0**。用于渲染 magpie 内核下发的 SVG 厂商/模型图标（`KernelIcons`）。以 `app/libs/androidsvg-1.4.jar` 随仓库和 APK 分发，许可全文见 [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0)。
- **Android 构建工具**：`aapt2`、`zipalign`、Android SDK 及相关工具的授权独立于本项目；公开仓库不应在未核实许可和再分发条件前附带工具二进制。
- **Shizuku API**：`app/libs/shizuku-*.jar`，来自 [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku)，用于可选的高级保活能力（需用户自行安装 Shizuku）。许可与再分发条件请以该项目上游仓库为准；未启用 Shizuku 时这些类不会被调用。

APK 在 `assets/MAGPIE_LICENSE.txt` 中保留了上游版权与 MIT 许可证全文，App 的「关于」页可查看。发布前仍应逐项检查随包第三方内容的适用许可证。
