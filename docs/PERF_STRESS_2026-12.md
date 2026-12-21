# 真实并发压测记录（2026-12，随 2.0.18 发布）

> 测试机：Windows 本机，AMD Ryzen 5 5600 / RX 6700 XT，ffmpeg 6.0.1（`h264_amf` 硬件编码可用）。
> 脚本：`scripts/stress-playback.ps1`；用例：`server/stream_stress_test.go::TestStressPlaybackTranscodeAndVaultExport`（默认跳过，`LINNAS_STRESS=1` 才运行）。

## 压测场景

同一时刻并发：

- 3 路 `/api/stream?vpath=/lib1/clip-*.avi&t=1` 转码流（每次真实调用 ffmpeg 生成 640x360 6s AVI 源，预热编码器探测后发起）；
- 3 个 16 MiB 保险箱临时导出任务（`POST /api/vault/temp?async=1`，第 2、3 个延迟 200ms 启动以模拟并发突发）。

## 实测结果（一次运行）

| 指标 | 结果 |
|---|---|
| 三路 stream HTTP 状态 | 全部 200 |
| stream 首字节 TTFB | 337 / 341 / 343 ms |
| stream 总耗时 | 1120 / 1131 / 1136 ms |
| stream 字节数 | 921,029 B（三路一致） |
| 三个导出任务终态 | 全部 done，各 16,777,216 B |
| 导出耗时 | 887 / 955 / 995 ms |
| 导出平均吞吐 | 18.0 / 17.2 / 16.1 MB/s |
| 整轮 wall time | 1195 ms |
| 失败数 | 0 |

## 结论与跟进

- 三路转码流与三路保险箱导出同时运行时全部成功，导出平均 16–18 MB/s，转码流 TTFB 约 340ms、2 秒内完成 6 秒片源；
- 导出让路策略（`activePlaybackStreams > 0` 时每 512KiB 块让出 25ms）未造成导出失败或明显拖尾；
- 本记录为单机一次采样，不代表目标低配 NAS / 机械盘场景；后续可在目标机复跑脚本并记录基线，同时观察 `X-Transcode-Cache: hit` 命中率与首帧时间。