package com.mg4.sentrykeeper.core.dvr

import android.content.Intent
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException

object DvrBinder {

    fun serviceIntent(): Intent =
        Intent().setClassName(DvrProtocol.DVR_PKG, DvrProtocol.DVR_CLS)

    fun suggestOnIntent(): Intent =
        Intent(DvrProtocol.ACTION_SUGGEST_ON)
            .setClassName(DvrProtocol.DVR_PKG, DvrProtocol.DVR_CLS)

    @Throws(RemoteException::class)
    fun getSubService(dvr: IBinder, name: String): IBinder? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DvrProtocol.DESC_DVR)
            data.writeString(name)
            if (!dvr.transact(1, data, reply, 0)) {
                return null
            }
            reply.readException()
            return reply.readStrongBinder()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    @Throws(RemoteException::class)
    fun setSwitch(sentry: IBinder, type: Int, on: Boolean, clientId: Int) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DvrProtocol.DESC_SENTRY)
            data.writeInt(type)
            data.writeInt(if (on) 1 else 0)
            data.writeInt(clientId)
            sentry.transact(4, data, reply, 0)
            reply.readException()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    @Throws(RemoteException::class)
    fun getSwitch(sentry: IBinder, type: Int): Int {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DvrProtocol.DESC_SENTRY)
            data.writeInt(type)
            sentry.transact(3, data, reply, 0)
            reply.readException()
            return reply.readInt()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    @Throws(RemoteException::class)
    fun registerStatusListener(sentry: IBinder, clientId: Int, callback: IBinder) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DvrProtocol.DESC_SENTRY)
            data.writeInt(clientId)
            data.writeStrongBinder(callback)
            sentry.transact(1, data, reply, 0)
            reply.readException()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun unregisterStatusListener(sentry: IBinder, clientId: Int, callback: IBinder) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DvrProtocol.DESC_SENTRY)
            data.writeInt(clientId)
            data.writeStrongBinder(callback)
            sentry.transact(2, data, reply, 0)
            reply.readException()
        } catch (_: Throwable) {
        } finally {
            reply.recycle()
            data.recycle()
        }
    }
}
