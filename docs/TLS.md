# TLS / HTTPS（自签证书 + TOFU）

LinNasPro 默认只跑 HTTP——局域网内网用、配置最省事。**在公共 WiFi / 公司网段 / 通过 Tailscale 远端访问时**，
同一网段的任何人都能嗅探到访问口令与会话令牌，这时候应当打开 HTTPS。

服务端用的是**自签证书**：家里没有公网域名，签不了 Let's Encrypt，所以客户端走 TOFU
（Trust On First Use，首次使用即信任）：第一次连上时记住证书指纹，之后每次握手都要求指纹一致，
不一致就拒绝连接。这比明文强得多——中间人必须同时在第一次就把你骗过去，而首次连接时你能看到并核对指纹。

## 一、端口

| 用途 | 端口 | 说明 |
|---|---|---|
| HTTP | 52780（`Config.Port`） | 默认，保持兼容，打开 TLS 后仍然监听 |
| UDP 发现 | 52781（`discoveryPort`） | mDNS/广播发现，与上游 LinNAS 错开 |
| **HTTPS** | **52782（`DefaultTLSPort = DefaultPort + 2`）** | 打开 TLS 后新增，可用 `tlsPort` 覆盖 |

新增端口而不是把 HTTP 端口改成 HTTPS，是为了不破坏仍在用旧地址的书签、脚本与其他设备；也满足
[docs/COEXISTENCE.md](COEXISTENCE.md) 的「端口不得与上游重名重值」硬约束。

## 二、打开 / 关闭

编辑数据目录下的 `config.json`（默认 `linnas-data/config.json`，位置见 `-data` 参数）：

```json
{
  "tlsEnabled": true,
  "tlsPort": 52782
}
```

重启服务端即可。启动日志会打印：

```
HTTPS 已启用:https://192.168.1.10:52782/
证书指纹: AB:CD:EF:...（64 位十六进制，用冒号分组）
证书覆盖: 192.168.1.10, 127.0.0.1, ::1, localhost, my-pc, my-pc.local
```

关闭（`tlsEnabled=false` 或删掉该键）后不再监听 52782，客户端下次连接会退回 HTTP。

## 三、证书

- 位置：`<数据目录>/tls/server.crt` 与 `tls/server.key`（crt 0644 / key 0600）。
- 算法：ECDSA P-256，10 年有效，`IsCA: true`（这样把它装进系统/浏览器信任库时可用作根）。
- **自动重签**：证书剩余不足 30 天、文件损坏、或**当前局域网 IP 不在证书覆盖范围里**（DHCP 换了地址）时，
  服务端启动会自动重签一份新证书——代价是客户端需要「重新信任」一次。
- 备份数据目录时把 `tls/` 一起备份，否则恢复后客户端要重新信任。

## 四、客户端行为

1. **自动升级**：在「连接服务器」页填 `192.168.1.10` 或 `http://192.168.1.10:52780` 时，App 会先请求
   公开接口 `GET /api/server/tls`；若服务端开了 TLS，就用 `https://192.168.1.10:52782` 做一次真实握手，
   通过后才把地址换成 HTTPS（第一次握手同时完成指纹固定，并弹一次「已加密连接，证书指纹 … 已记录」）。
   握手失败（例如证书已变）则保留原来的 HTTP 地址，不会把 App 卡在连不上的地址上。
2. **指纹固定**：指纹存在本地（按 `host:port` 记），之后每次 HTTPS 握手都要比对；
   不一致会拒绝连接并提示「服务器证书指纹已变化」，同时列出「已记录 / 本次收到」两串指纹。
3. **覆盖范围**：共享 OkHttp 客户端（含图片加载）、检查更新、传输服务、
   以及进程级 `HttpsURLConnection` 默认信任链（ExoPlayer 播放走这条）。系统 `DownloadManager`
   是独立进程注入不了——App 的下载本来就统一走 `TransferService`，不受影响。
4. **查看与重新信任**：设置 →「连接与账号」→「服务器与安全」会显示当前连接的证书指纹，
   点这一行可以在确认后清除指纹（下次连接重新记录）。**只有在你确实换过服务器 / 重装过服务端时才这样做**——
   被中间人劫持的情况下点它等于放行攻击者。

## 五、在电脑上核对指纹

```powershell
# 服务端自己的说法(登录后)
curl.exe -H "X-Token: <你的口令>" http://192.168.1.10:52780/api/server/tls
# 直接读证书
openssl s_client -connect 192.168.1.10:52782 -servername 192.168.1.10 </dev/null 2>/dev/null |
  openssl x509 -noout -fingerprint -sha256
```

两处结果（去掉冒号、统一大写）应当完全一致。

## 六、浏览器访问（信任引导）

浏览器会红警告「不安全」——因为服务端用的是自签证书，浏览器没有理由信任它。
证书里已经写入本机 IP / 主机名，所以只要**把这张证书装进「浏览器所在那台机器」的信任库**，
`https://192.168.1.10:52782/` 就不会再拦。

### 6.1 推荐路径：Web 设置页一键搞定

打开 Web 管理端 → **设置 → HTTPS/TLS** → 「证书信任引导」：

1. **下载证书** —— 点一下拿到 `linnaspro-server.crt`（PEM，就是 `<数据目录>/tls/server.crt` 同一个文件）；
2. **信任到本机** —— 仅管理员可见。服务端会在这台电脑上执行
   `certutil -user -addstore Root linnaspro-server.crt`，把证书装进**当前用户**的受信任根证书库，
   装完提示「如浏览器仍拦截，请重启浏览器」；
3. **手动步骤** —— 点上面任意一个按钮后，下面会列出照做即可的步骤；
   浏览器在**手机 / 另一台 PC** 上时，页面会按**浏览器所在那台机器**的平台给步骤
   （Windows / macOS / Linux / Android / iOS 各一套），而不是服务端的平台。

> 「信任到本机」只在**跑服务端的这台电脑**上有意义——装的是这台机器的信任库。
> 浏览器在别的设备上时，照第 3 步的手动步骤走即可。

### 6.2 不用 Web 界面时的等价做法

1. 下载：`GET /api/server/tls/cert`（**免登录**，证书是公开信息，不含私钥）；
2. Windows：双击 → 安装证书 → 受信任的根证书颁发机构；
3. 之后 `https://192.168.1.10:52782/` 不再报警。

macOS：双击 → 钥匙串访问 → 拖进「登录」钥匙串 → 展开「完全信任此证书时使用」→ 勾「始终信任」。
Linux：复制到 `/usr/local/share/ca-certificates/linnaspro.crt` → `sudo update-ca-certificates`。

### 6.3 两个接口

| 接口 | 权限 | 作用 |
|---|---|---|
| `GET /api/server/tls/cert` | 公开 | 下发证书 PEM（`Content-Disposition: attachment`，文件名 `linnaspro-server.crt`） |
| `POST /api/server/tls/trust` | 仅管理员 | 让服务端把证书装进本机信任库；返回 `{ok, supported, store, output, message, steps}` |

`ok=false` 且 `supported=false` = 这台机器不支持自动安装（按 `steps` 手动来）；
`ok=false` 且 `supported=true` = 支持但执行失败，`message` 里带 certutil 的原始输出。
非 Windows 构建不支持自动安装，返回手动步骤。

`curl` 用 `-k` 跳过校验仅用于临时排查，不要写进脚本长期使用。

## 七、Tailscale / 域名

- 通过 Tailscale 访问时，服务启动后新增的 Tailscale IP 会触发一次自动重签（新 IP 进证书），
  客户端需要重新信任一次；也可以直接用 MagicDNS 名称（`my-pc.tailnet-name.ts.net`）访问，
  证书里会带上主机名。
- 反向代理（Caddy / nginx）场景：让代理做 TLS 终结，服务端保持 HTTP，客户端填代理地址即可，
  不需要打开 `tlsEnabled`。

## 八、已知取舍

- 指纹变化时的提示是「拒绝 + 让你决定」，没有做证书透明度 / 钉扎多证书轮换；对家庭 NAS 足够。
- mDNS 广播仍只播 HTTP 地址，服务端启动日志里给出的 HTTPS 地址需要手动填一次（自动发现先连 HTTP，
  再由上面第 4 节的流程自动升级）。
- 浏览器直链下载（`GET /api/app/apk?file=…`）仍要求口令，一次性下载票据仍在待办（安全评审 #16）。
