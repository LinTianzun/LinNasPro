# Android 签名密钥备份

正式签名密钥 `android/keystore/linnaspro-release.jks` 与口令文件 `android/keystore/keystore.properties` 已在 `.gitignore`，**只在本机**。一旦丢失，已安装用户将无法通过「检查更新」升级（签名不一致只能卸载重装）。

## 备份要求

1. 至少两份离线介质（U 盘 / 私有网盘 / 密码管理器附件），其中一份异地。
2. 口令单独存（密码管理器 / 纸质铅封），不要与 `.jks` 放在一起。
3. 每次更换密钥后重新备份，并记录 `SHA256` 与备份日期。
4. 校验：`keytool -list -v -keystore linnaspro-release.jks` 能列出 `CN=LinNasPro` 即完整。

## 一键备份

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\backup-keystore.ps1 -Destination D:\backup\keys
```

脚本只复制密钥与属性文件并打印 SHA256，**不会**读取或打印口令。
