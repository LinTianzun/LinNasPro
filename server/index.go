package main

// index.go 已按职责拆分(纯重构,无行为变化;本文件只留领域地图):
//   index_store.go     —— 入口/结构体/共享助手(OpenIndex/schema 迁移/NeedsScan/Snapshot)
//   index_scan.go      —— 全量扫描管道(ScanAll/scanLib/stageLib/swapStaging/RescanLib)
//   index_update.go    —— 增量索引更新(IndexChange/UpdatePaths/insertSubtree)
//   index_reconcile.go —— 周期性增量对账(ReconcileLib/ReconcileAll/RemoveLibRows)
//   index_search.go    —— 搜索查询(Search/QueryMedia/Stats/Status + 查询助手)
//   index_media.go     —— 媒体库(MediaUnderPaths/BackfillTakenTimes EXIF 回填)
//   index_agg.go       —— overview 聚合缓存
//   api_index.go       —— HTTP 处理层
