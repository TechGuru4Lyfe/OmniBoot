package com.techguru.omniboot

import android.app.Application
import com.techguru.omniboot.engine.Library
import com.techguru.omniboot.engine.Shell

class OmniApp : Application() {
    val library by lazy { Library(this) }
    val shell by lazy { Shell(this) }
}
