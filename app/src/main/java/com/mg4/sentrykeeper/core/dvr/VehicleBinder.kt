package com.mg4.sentrykeeper.core.dvr

import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException

/**
 * 整车服务里唯一用到的一项：按单个 key 读动力电池电量。
 * 只读一个 key，不订阅推送、不全量读。
 *
 * 权限：读 key 需要 `zone.permission.vehicle.DEVICE_GET`（声明即授予），
 * 缺它是直接抛安全异常，不是返回空值。
 */
object VehicleBinder {

    /** 从整车 Binder 池里取子服务；取不到返回 null。 */
    @Throws(RemoteException::class)
    fun querySubService(pool: IBinder, index: Int): IBinder? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DvrProtocol.DESC_VEHICLE_POOL)
            data.writeInt(index)
            pool.transact(DvrProtocol.TX_QUERY_BINDER, data, reply, 0)
            reply.readException()
            return reply.readStrongBinder()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    /**
     * 读单个 float key；只有回包成功码 [DvrProtocol.READ_SUCCESS] 且 has != 0 才是有效读数，
     * 其余（未实现、无权限、键不存在）一律返回 null。
     *
     * 请求里写的是「期望返回码」[DvrProtocol.READ_REQUESTED_CODE]：它和回包成功码碰巧同为 2000，
     * 但语义不同（一个是我们要求车机怎么回，一个是车机回了什么），不要合成一个常量。
     */
    @Throws(RemoteException::class)
    fun readFloat(service: IBinder, desc: String, key: String): Float? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(desc)
            data.writeString(key)
            data.writeInt(1)
            data.writeInt(DvrProtocol.READ_REQUESTED_CODE)
            data.writeString(null)
            data.writeString("java.lang.Float")
            data.writeValue(0f)
            data.writeValue(null)
            service.transact(DvrProtocol.TX_READ, data, reply, 0)
            reply.readException()
            val code = reply.readInt()
            val has = reply.readInt()
            if (code != DvrProtocol.READ_SUCCESS || has == 0) return null
            reply.readInt()
            reply.readString()
            reply.readString()
            val value = reply.readValue(VehicleBinder::class.java.classLoader)
            return (value as? Number)?.toFloat()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    /** 读动力电池 SOC：0–100 的百分数原值；读不到返回 null。 */
    fun readSocPercent(bms: IBinder): Float? =
        readFloat(bms, DvrProtocol.DESC_BMS, DvrProtocol.KEY_SOC_PERCENT)
}
