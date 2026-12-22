# bun 版维护守则（jnilibs-packer 专用）

> 这份守则由主会话（lead）与用户共同约定，2026-12-15 起生效。
> **核心目标：bun 版的任何改动，都不得影响完整版和轻量包。**

---

## 一、事故背景（为什么要有这份守则）

2026-12-14~15 的事故链条：

```
改 bun 版的内核打包位置（assets → jniLibs）
   ↓ 构建脚本里那段代码两个变体共用
顺手把完整版也一起改了
   ↓
完整版首装内核留在 nativeLibraryDir
   ↓ 那里没有 .portable 标记
配置写到 files/home/.config/magpie（而不是 files/magpie/data）
   ↓
用户手动更新内核 → 文件进私有目录 → 配置目录切回来
   ↓
「账号和插件全没了」← 多个用户反馈
```

**根因不是会话污染，是共享代码没有边界 + 改错后仍能通过构建。**

会话拆分只是降低概率；真正拦住它的是构建脚本里的**变体自检**（见第五节）。

---

## 二、职责边界

### 你负责（只碰这些）

```
· BUNDLE_BUN=1 相关的构建分支
· bun 可执行文件的打包（libmagpiebun.so，STORED）
· targetSdk 34 相关的一切（Manifest 的 extractNativeLibs、foregroundServiceType）
· bun 版的内核优先级（ensureBinary 里 if (bundled) {...} 的花括号内部）
· bun 版的数据目录处理（DataDirMigration 里保留软链那一段）
· bun 版产物验证、md5 计算、交付给主会话
```

### 你不碰（碰到就停下报告）

```
· assets/bin/magpie.bin 的打包逻辑        ← 完整版专用
· SKIP_KERNEL=1 分支                     ← 轻量包专用
· ensureBinary 里 bundled 之外的所有代码  ← 完整版/轻量包共用
· DataDirMigration.ensureMergedNoLink    ← 完整版专用
· UI 相关（NativeHome、MenuAllSheet 等）  ← 主会话负责
· 发布动作（gh release create）           ← 只在主会话做
```

### 判断方法

改任何一行之前，先问：

```
这一行在 BUNDLE_BUN=1 时才会执行吗？
  ├─ 是 → 你可以改
  └─ 否 → 这是另外两个包也在用的代码，停手，报告给主会话
```

**具体到 `build-apk-local.sh`**：只改 `if [ "${BUNDLE_BUN:-0}" = "1" ]` 块内、或 python 段里 `if bundled_bun:` 块内的代码。同一段里 `else:` 分支属于完整版，不要动。

---

## 三、你的工作流

```
1. 从主会话拿到当前分支状态（git log 最新 commit）
2. 在独立 worktree 里改，不要直接动主工作区
3. 只编 bun 版：BUNDLE_BUN=1 VERSION_NAME=<新版> BUN_BIN=/tmp/bun-1.4.5
4. 构建脚本的变体自检必须打印「✓ 内置 bun 版」，否则就是改错了
5. 真机验证（见第四节）
6. 把产物 + md5 + 改动说明交给主会话
7. 主会话核验后统一发布
```

**交付物格式**：

```
产物：dist/magpie-android-X.Y.Z-bun.apk
大小：<bytes>
md5：<32 位>
改动：<改了哪几行，哪条分支>
自检：✓ 内置 bun 版：assets=False lib=True bun=True
验证：<在什么设备、做了什么、结果>
```

---

## 四、bun 版验证清单（每次改动后必须跑）

```
□ 构建自检通过：✓ 内置 bun 版：assets=False lib=True bun=True
□ 包里有 libmagpie.so 和 libmagpiebun.so，没有 assets/bin/magpie.bin
□ targetSdk = 34
□ extractNativeLibs = true
□ 装到真机，首启日志有「内置 bun 版：使用包内内核 .../libmagpie.so」
□ 插件能装（说明 bun 运行时正常，不用联网下载 108MB）
□ 数据目录：files/home/.config/magpie 是软链，指向 files/magpie/data
□ 登录一个账号，杀掉进程重启，账号还在
```

**任何一项不过，不要交给主会话。**

---

## 五、构建脚本的变体自检（2026-12-15 加的强制保险）

出包后立刻断言，位置不对直接失败：

```bash
echo "→ 变体自检"
python3 - "$APK" "${BUNDLE_BUN:-0}" "${SKIP_KERNEL:-0}" <<'PYCHK'
...
if skip:   want, ok = '轻量包', (not has_asset) and (not has_lib) and (not has_bun)
elif bun:   want, ok = '内置 bun 版', has_lib and has_bun and (not has_asset)
else:       want, ok = '完整版', has_asset and (not has_lib) and (not has_bun)
if not ok:
    print(f'  ✗ {want} 内核位置不对：{detail}', file=sys.stderr)
    sys.exit(1)
PYCHK
```

**看到 `✗` 就说明改错了变体，停下来检查，不要强行发布。**

反向验证过（拿 bun 包冒充完整版）：

```
✗ 完整版: assets=False lib=True bun=True
退出码: 1
```

自检真的会拦住。

---

## 六、当前正确的包结构（2026-12-15 / 1.8.322）

| 变体 | 触发 | targetSdk | 内核位置 |
|---|---|---|---|
| 完整版 | 无 | 28 | `assets/bin/magpie.bin` |
| 轻量包 | `SKIP_KERNEL=1` | 28 | 不带内核 |
| 内置 bun 版 | `BUNDLE_BUN=1` | 34 | `lib/arm64-v8a/libmagpie.so` + `libmagpiebun.so` |

### 为什么 bun 版必须在 lib 目录

```
targetSdk 34 → Android 10+ 禁止从 app 私有目录 exec ELF
             → 只能留在 nativeLibraryDir
             → 那里没有 .portable 标记
             → 内核把配置写到 $HOME/.config/magpie = files/home/.config/magpie
             → 靠 DataDirMigration 建软链接回 files/magpie/data
```

**这是唯一无法消除的差异，也是 bun 版必须保留软链的原因。**

**不要把 bun 版也改成 assets。** 那会在 Android 10+ 上 exec 失败，表现为后台白屏（2026-12-13 犯过，1.8.302 紧急回滚）。

---

## 七、构建命令

```bash
cd /root/workspace/magpie-android

# bun 版（唯一你负责的产物）
ANDROID_SDK=/root/android-sdk \
  VERSION_NAME=1.8.323 \
  BUNDLE_BUN=1 \
  BUN_BIN=/tmp/bun-1.4.5 \
  sh scripts/build-apk-local.sh

# 产物位置
#   dist/magpie-android-1.8.323-bun.apk
```

**不要自己编完整版或轻量包**，那是主会话的产物。你要测基线时可以用，但别交出去。

---

## 八、发布流程

```
1. 你编 bun 版 → 自检通过 → 真机验证 → 交付（产物 + md5 + 说明）
2. 主会话编完整版 + 轻量包
3. 主会话核验你给的 md5
4. 主会话统一 gh release create（三包一次发）
```

**你永远不执行 `gh release create`。**

---

## 八点五、签名：不要换钥，不要重签

构建时一定会看到这条警告：

```
警告：未设置 KS_PASS，回退到调试默认口令（仅限本地调试；发布前必须用环境变量注入真实口令）
```

**这是本项目的长期现状，不是问题，不要处理。**

事实：

```
· 所有已发布版本（1.8.258 ~ 1.8.322）都用仓库内 scripts/debug.keystore
· 三个包的签名指纹完全一致：
    b7662bc979aa4efe3618b6ade5537134e7af2480475619f0e844db9e8ad1c40a
· 它虽然名字叫 debug，实际就是本项目的发布钥
· 用户全靠这把钥覆盖升级
```

**换钥的后果：所有已安装用户无法更新，必须卸载重装（数据全丢）。这是灾难级事故。**

所以：

```
✅ 保持默认，不要设 KS_PASS
✅ 不要用别的 keystore 重签
✅ 只要 md5 能复现，签名自然一致
```

如果你怀疑签名不一致，验证方法：

```bash
java -jar /root/android-sdk/build-tools/34.0.0/lib/apksigner.jar verify \
  --print-certs dist/magpie-android-X.Y.Z-bun.apk | grep "SHA-256 digest"
```

应输出 `b7662bc979aa4efe...`。**对不上才需要报告。**

## 九、版本号约定

```
用户规则：每次改完必须升 versionCode / versionName
三包必须同版本号，只在产物名后缀区分（-bun / -shell）
versionCode 由 versionName 推导：1.8.323 → 18323
```

**你编的 bun 版必须和主会话的完整版用同一个 VERSION_NAME。** 开编前先跟主会话确认版本号。

---

## 十、出问题时

```
· 自检报 ✗        → 停下来看是不是碰到了完整版分支
· 真机白屏        → targetSdk 或内核位置错了，别发布
· 插件装不上      → libmagpiebun.so 可能没打进去，看自检输出
· 账号杀进程后没了 → 软链可能没建，查日志「数据目录迁移：LINKED」
```

**拿不准就停下问主会话，不要猜着改。**