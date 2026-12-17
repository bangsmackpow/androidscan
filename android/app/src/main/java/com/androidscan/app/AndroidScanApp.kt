package com.androidscan.app

import android.app.Application
import com.androidscan.app.data.ScanDatabase

class AndroidScanApp : Application() {
    val database: ScanDatabase by lazy { ScanDatabase.get(this) }
}
