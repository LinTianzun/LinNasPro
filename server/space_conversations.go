package main

// space_conversations.go 已按职责拆分为三个文件(纯重构,无行为变化):
//   space_conv_helpers.go —— 纯函数助手(convID 规范化/设备成员/dedupe)+ 类型定义 + schemaV2
//   space_conv_store.go  —— 会话存储层(附件密钥/下载记录/限流/会话查询与变更)
//   space_conv_handlers.go —— HTTP 处理器(会话列表/创建/更新/离开/删除/peers/downloads)
