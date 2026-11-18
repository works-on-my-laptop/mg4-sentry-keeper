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
}
