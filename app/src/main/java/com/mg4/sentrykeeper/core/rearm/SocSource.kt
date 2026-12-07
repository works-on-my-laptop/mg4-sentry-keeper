package com.mg4.sentrykeeper.core.rearm

/**
 * 动力电池电量（SOC）能力接口。
 *
 * 返回百分比原值（0–100，车机给的就是百分数本身）。**读不到时抛异常并带上原因**
 * （核心链路 / 整车服务 / BMS 子服务取不到，或 Binder 事务失败——例如 SecurityException），
 * 补开控制器把异常串原样记进 soc_unavailable.err；只有车机明确回了非成功码才返回 null。
 * 值域校验不在这里做：实现只管把车机给的数原样交出来，由补开控制器统一判合法。
 */
interface SocSource {
    /** 读一次当前电量；读不到抛异常说明原因，车机明确回非成功码时返回 null。 */
    suspend fun readPercent(): Float?
}
