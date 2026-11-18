package com.mg4.sentrykeeper.core.dvr

import android.os.Binder
import android.os.Parcel
import android.os.RemoteException

class StatusCallback(
    private val onStatus: (type: Int, status: Int) -> Unit,
) : Binder() {

    init {
        attachInterface(null, DvrProtocol.DESC_STATUS)
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code == 1) {
            data.enforceInterface(DvrProtocol.DESC_STATUS)
            val type = data.readInt()
            val status = data.readInt()
            reply?.writeNoException()
            onStatus(type, status)
            return true
        }
        try {
            reply?.writeNoException()
        } catch (_: Throwable) {
        }
        return true
    }
}
