package main

// backup.go 已按职责拆分为四个文件(纯重构,无行为变化):
//   backup_core.go     —— 类型定义/备份管理器(load/save/execute)
//   backup_stream.go  —— 备份流(条目收集/tar.gz 写入/分块读写)
//   backup_verify.go —— 校验与 HTTP 处理器(verify/status/run)
//   backup_scheduler.go —— 调度与告警(scheduler/alerts/drill)
