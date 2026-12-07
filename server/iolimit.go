package main

// bgIO 是后台重 IO 任务(正文抽取、索引扫描、对账、巡检签名)共用的全局信号量,
// 容量 4(T-12:原为 2)。它只负责限流,不改变业务语义:拿不到槽位就排队等待。
// 这样在浏览/播放等前台请求之外,后台任务不会同时把磁盘读满。
// 调到 4 的依据:现代数据盘多为 NVMe / 多盘并行,2 个槽位会让索引与巡检
// 互相排队、对账等任务明显变慢;4 个并发仍远低于磁盘的实际承受能力,
// 且前台请求不经此信号量,不受影响。如需回退改回 2 即可。
var bgIO = make(chan struct{}, 4)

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
