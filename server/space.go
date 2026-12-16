package main

// ============================================================
//  对话空间:同一账号的 Web 与 Android 之间的私密空间。
//  - 消息与附件元数据存 DataDir/space.db,索引重建进 index.db;
//  - 附件文件落 DataDir/space/files/<附件ID>.bin,不经通用存储;
//  - 按账号隔离(playbackUserKey,未登录的局域网访客模式用 guest);
//  - 附件与对话走分片上传协议(init 由本文件提供,chunk/status/complete
//    走 /api/upload/*),complete 时写附件表并按消息引用文件入库。
// ============================================================

// 对话空间已按职责拆分为三个文件(纯重构,无行为变化):
//   space_store.go       —— 数据层(存储/配额/状态/清理)
//   space_handlers.go   —— HTTP 处理器(状态/消息/发送/删除/转发/zip 分享)
//   space_attachments.go —— 附件与上传(附件/缩略图/保存/上传收尾)
