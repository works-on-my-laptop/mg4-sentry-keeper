package com.mg4.sentrykeeper.core.dvr

object DvrProtocol {

    const val CORE_PKG = "com.zone.service.coreservicemanagerservice"
    const val CORE_CLS = "com.zone.service.coreservicemanagerservice.ServiceManagerService"
    const val DESC_CORE = "com.zone.api.coreservice.ICoreServiceManager"
    const val DESC_CORE_LISTENER = "com.zone.api.coreservice.IBinderConnectionListener"

    const val TX_BIND_CORE_SERVICE = 19
    const val TX_GET_SERVICE_BINDER = 16
    const val TX_UNBIND_CORE_SERVICE = 20

    const val DVR_SERVICE = "DvrService"

    /** getServiceBinder 的 subName 参数：DVR 服务没有子名，探针里写的就是空串。 */
    const val DVR_SUB = ""

    const val DVR_PKG = "com.zone.service.dvr"
    const val DVR_CLS = "com.zone.service.dvr.DvrService"
    const val SUB_SENTRY = "sentrymode"

    const val ACTION_SUGGEST_ON = "com.zone.service.dvr.sentrymode.SUGGEST_CARD_SET_SWITCH"
    const val ACTION_SUGGEST_DVR = "com.zone.service.dvr.sentrymode.SUGGEST_CARD_LAUNCH_DVR"

    const val DESC_DVR = "com.zone.api.dvr.IDvr"
    const val DESC_SENTRY = "com.zone.api.dvr.ISentryModeManager"
    const val DESC_STATUS = "com.zone.api.dvr.callback.ISentryModeStatusListener"

    const val SW_MAIN = 0
    const val SW_ALARM = 1
    const val SW_OUT_REMOTE = 2
    const val SW_RECOMMEND = 3

    const val STS_ON = 1
    const val STS_OFF = 2
    const val CLIENT_AUTO = 10000

    // 整车服务：VehicleServerService → 整车 Binder 池 → BMS 子服务 → 按 key 读单个值
    const val VEHICLE_SERVICE = "VehicleServerService"

    /** getServiceBinder 的 subName 参数：整车服务没有子名，探针里写的就是空串。 */
    const val VEHICLE_SUB_NAME = ""
    const val DESC_VEHICLE_POOL = "com.zone.api.vehicle.IBinderPool"
    const val DESC_BMS = "com.zone.api.vehicle.function.bms.IBmsService"

    const val TX_QUERY_BINDER = 1
    const val TX_READ = 4

    const val POOL_BMS = 10
    const val KEY_SOC_PERCENT = "BMS_SOC_PERCENT"

    /** `read` 请求里写的「期望返回码」：车机按它挑回包格式，写别的会拿不到值。 */
    const val READ_REQUESTED_CODE = 2000

    /** `read` 回包里的成功码：只有它（且回包里 has 非 0）才是有效读数。 */
    const val READ_SUCCESS = 2000
}
