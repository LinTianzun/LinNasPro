package main

// index.go 已按职责拆分为三个文件(纯重构,无行为变化):
//   index_store.go  —— 数据层(类型定义/OpenIndex/schema/扫描入库/对账)
//   index_search.go —— 搜索查询(Search/QueryMedia/Stats/Status + 查询助手)
//   index_media.go  —— 媒体库(MediaUnderPaths/BackfillTakenTimes EXIF 回填)
