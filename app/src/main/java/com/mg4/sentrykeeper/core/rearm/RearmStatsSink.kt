package com.mg4.sentrykeeper.core.rearm

/**
 * 补开成功的统计出口：**只在** [KeeperController.requestOn] 回读确认「整车已接受」时调用一次。
 *
 * attach / 回调 / 巡检读到的 ON 不是补开成功，不走这里；请求发出没被接受也不走这里。
 * 接口不是 suspend：落盘由实现方异步做（服务的应用级协程写 DataStore），不阻塞请求链；
 * 默认 [Noop] 让纯时序单测不必关心统计。
 */
fun interface RearmStatsSink {

    /** [atMillis] 用控制器自己的时间源，保证与「回读这一刻」同源。 */
    fun recordSuccess(atMillis: Long)

    companion object {
        val Noop: RearmStatsSink = RearmStatsSink { }
    }
}
