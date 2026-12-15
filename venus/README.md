# SimControl 小米 11 版 3.4.2

适用于 Xiaomi 11（venus）Android 14。原生地区工具仅放行 HyperOS OS2.0.3.0.UKBMIXM 固件。

[查看 venus 版本及校验文件](https://github.com/RainSun0322/SimControl/releases?q=venus-v) · [查看自动构建](https://github.com/RainSun0322/SimControl/actions?query=workflow%3A%22Venus+APK%22+branch%3Avenus)

## 卡 1 · 单卡触发

首次使用时，在 APatch 授权「双卡网络 · 小米 11」，在 Vector 启用模块并设置下方作用域。首页选择卡 1，开启 Wi-Fi 通话，确认 SIM 归属地区并应用。

首次应用后，在「Wi-Fi 通话 → 卡 1 · 单卡触发」中按需开启以下选项。

| 选项 | 作用 |
| --- | --- |
| 重启或换卡后跟随当前 SIM 唤起 | 记住卡 1 的开启请求。重启、拔插或更换 SIM 后，等当前 SIM 和 Wi-Fi 就绪，按新卡归属地恢复通话 |
| 自动修复基带漫游通话 | 单卡飞行模式下，确认通话空闲和蜂窝脱网后检查基带漫游开关。检测到关闭时备份、启用并校验，再热刷新一次 |

手动关闭后，点「重新开启 Wi-Fi 通话」恢复。手动换卡流程可在首页点「确认当前 SIM 并开启」。卡 1 单卡开启会关闭同卡蜂窝，设置本地仅 Wi-Fi、开启漫游 Wi-Fi 通话，并请求漫游仅 Wi-Fi。漫游偏好以运营商回读为准。

应用按当前 SIM 同步持久地区，短暂断开 Wi-Fi 再重连。热点缺少 DNS 时临时补全解析。等待 15 秒后，应用复核地区和 IMS 状态，在等待注册时复查同一网络的 DNS，保持 Wi-Fi 通话开启。看到「VoWiFi 已注册，连续三次确认 IWLAN」即完成。

注册后以 IMS 的 IWLAN 承载和 Wi-Fi 语音能力为准。基带可能自行更新持久地区。实测过程见[验证记录](VERIFICATION.md)。

| 操作 | 用途 |
| --- | --- |
| 跟随 SIM 并补全 DNS | 同步 SIM 地区。热点缺少 DNS 时，给本次 Wi-Fi 连接和高通网络服务补充 1.1.1.1 与 223.5.5.5。下次连接重新获取网络设置 |
| 跟随 SIM 并重试 | 备份卡 1 的 IMS 持久地区，按当前 SIM 归属地更新，重连时复核 |
| 使用当前地区重试 | 保留持久地区并触发 Wi-Fi 通话 |
| 恢复地区 | 恢复手机首次备份记录的卡 1 持久地区 |

状态页分别显示通话开关、运营商注册、IMS 国家码回应和 EFS 持久值。手机的 `/data/adb/simcontrol-venus/` 保存地区备份 `sip0-OS2.0.3.0.UKBMIXM.bin` 和漫游开关备份 `se0-OS2.0.3.0.UKBMIXM.bin`。恢复地区使用应用内「恢复地区」。内置工具的 `restore-roaming0` 命令接收当前 SIM 的两位大写国家码，按备份恢复卡 1 漫游字段。

所有在用卡均选择关闭蜂窝且有卡使用 Wi-Fi 通话时，系统进入飞行模式并保留 Wi-Fi。另一张允许蜂窝的卡上线后，自动退出该模式。状态页的「蜂窝搜索 → 查看详情」显示基带驻网结果。

恢复蜂窝时，在首页打开该卡「蜂窝搜索」，点「应用更改」。该卡的 Wi-Fi 通话随之关闭。通话偏好可在系统开关与漫游偏好页调整。

## 安装与更新

在已授权 Root 的 ADB 终端执行以下命令，随后重新启动手机加载模块。

```powershell
adb push SimControl-venus-3.4.2.apk /data/local/tmp/SimControl-venus.apk
adb shell su -c 'pm install -r --force-queryable /data/local/tmp/SimControl-venus.apk'
adb shell su -c '/data/adb/lspd/cli modules enable io.github.wificalling.simcontrol.venus'
adb shell su -c '/data/adb/lspd/cli scope add io.github.wificalling.simcontrol.venus com.android.phone/0 com.android.systemui/0 org.codeaurora.ims/0 com.qualcomm.qti.cne/0'
```

## 电脑操作

在项目根目录运行 `python venus/control.py` 查看状态。sim0 对应卡 1，sim1 对应卡 2。`python venus/control.py --slot 1 mode 0` 将卡 1 设为仅 Wi-Fi。

```powershell
python venus/control.py --venus reopen
python venus/control.py --venus status
```

`sim`、`retry`、`restore` 分别对应同步 SIM 地区重试、保留地区重试和恢复地区。

data、roaming 分别控制移动数据和漫游 Wi-Fi 通话，0 为关闭，1 为开启。mode、roamMode 分别控制本地和漫游偏好，0、1、2 分别为仅 Wi-Fi、蜂窝优先、Wi-Fi 优先。双卡方案由首页统一管理。

以下命令用于刷新和检查每卡无线电、IMS、国家码及注册状态。

```powershell
adb shell su -c 'content call --uri content://io.github.wificalling.simcontrol.venus.config --method refreshStatus'
adb shell dumpsys activity provider io.github.wificalling.simcontrol.venus/io.github.wificalling.simcontrol.ConfigProvider
```

## 自动构建与发布

向 `venus` 推送或提交 PR 后，GitHub Actions 运行测试并从源码编译 ARM64 工具和 APK。配置签名后，推送会生成 `venus-apk` 构建产物，包含签名 APK 与校验文件，保留 14 天。

发布时递增 `venus/AndroidManifest.xml` 中的 `versionCode`，将 `versionName` 设为 `X.Y-venus` 或 `X.Y.Z-venus`，推送到 `venus`。构建通过后，给该提交推送对应的 `venus-vX.Y` 或 `venus-vX.Y.Z` 标签。工作流会核对分支和版本，再创建 GitHub Release。

例如，发布 3.4 使用以下命令。

```sh
git tag venus-v3.4
git push https://github.com/RainSun0322/SimControl.git refs/tags/venus-v3.4
```

在仓库 Secrets 中设置 `VENUS_KEYSTORE_BASE64` 和 `VENUS_STORE_PASSWORD`，分别保存 Base64 编码的签名文件和口令。在 Variables 中设置 `VENUS_CERT_SHA256`，填写对应证书的 SHA-256 指纹。小米 11 版本通过 `venus-v` 标签独立发布，仓库 Latest 入口留给主分支。

## Windows 构建

使用 JDK 21、Android SDK 34、Zig 0.13.0 和本地 Android 签名。每次构建都会从源码编译 ARM64 地区工具。

```powershell
python venus/test.py --jdk "JDK目录/bin"
python venus/build.py --jdk "JDK目录/bin" --build-tools "SDK目录/build-tools/35.0.0" --sdk-jar "SDK目录/platforms/android-34/android.jar" --zig "Zig目录/zig.exe" --ks "调试签名.jks" --output SimControl-venus-3.4.2.apk
```

小米 11 版基于 [SimControl](https://github.com/RainSun0322/SimControl/tree/e1ebc755405462cce1eb1772f8cb37884b84610f)。地区工具使用 [VoWiFiX 的 DIAG 通信代码](https://github.com/iniwex5/VoWiFiX/blob/990ba9b046b472ac7941d4a87262ccf15dc20df9/efs-tool/vowifix_efs.c)，源码和 GPLv3 许可位于 `venus/native`。
