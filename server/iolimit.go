package main

// bgIO 是后台重 IO 任务(正文抽取、索引扫描、对账、巡检签名)共用的全局信号量,
// 容量 2。它只负责限流,不改变业务语义:拿不到槽位就排队等待。
// 这样在浏览/播放等前台请求之外,后台任务不会同时把磁盘读满。
var bgIO = make(chan struct{}, 2)

// acquireBGIO 占用一个后台 IO 槽位,没有空位时阻塞。
func acquireBGIO() { bgIO <- struct{}{} }

// releaseBGIO 释放一个后台 IO 槽位。
func releaseBGIO() { <-bgIO }

// withBGIO 在后台 IO 限流内执行 fn。
func withBGIO(fn func()) {
	acquireBGIO()
	defer releaseBGIO()
	fn()
}
