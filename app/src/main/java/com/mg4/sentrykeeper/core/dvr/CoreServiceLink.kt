package com.mg4.sentrykeeper.core.dvr

import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException

object CoreServiceLink {

    fun intent(): Intent = Intent().setClassName(DvrProtocol.CORE_PKG, DvrProtocol.CORE_CLS)

    class Listener : Binder() {
        init {
            attachInterface(null, DvrProtocol.DESC_CORE_LISTENER)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            try {
                reply?.writeNoException()
            } catch (_: Throwable) {
            }
            return true
        }
    }

    @Throws(RemoteException::class)
    fun bindCoreService(core: IBinder, listener: IBinder): Int {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DvrProtocol.DESC_CORE)
            data.writeStrongBinder(listener)
            core.transact(DvrProtocol.TX_BIND_CORE_SERVICE, data, reply, 0)
            reply.readException()
            return reply.readInt()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    @Throws(RemoteException::class)
    fun getServiceBinder(
        core: IBinder,
        tpsName: String,
        serviceName: String,
        subName: String,
    ): IBinder? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DvrProtocol.DESC_CORE)
            data.writeString(tpsName)
            data.writeString(serviceName)
            data.writeString(subName)
            core.transact(DvrProtocol.TX_GET_SERVICE_BINDER, data, reply, 0)
            reply.readException()
            return reply.readStrongBinder()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun unbindCoreService(core: IBinder, listener: IBinder) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DvrProtocol.DESC_CORE)
            data.writeStrongBinder(listener)
            core.transact(DvrProtocol.TX_UNBIND_CORE_SERVICE, data, reply, 0)
            reply.readException()
        } catch (_: Throwable) {
        } finally {
            reply.recycle()
            data.recycle()
        }
    }
}
