package com.rosan.installer

import android.app.Application
import android.content.Context
import android.os.Build
import com.hello.sandbox.app.VirtualContainerBootstrap
import com.hello.sandbox.proxy.ProxyManifest
import io.github.community.gtp.host.ContainerProcesses
import io.github.community.gtp.runtime.GtpPackStore
import com.kieronquinn.monetcompat.core.MonetCompat
import com.rosan.installer.core.crash.CrashHandler
import com.rosan.installer.core.env.AppConfig
import com.rosan.installer.di.init.appModules
import com.rosan.installer.ui.gtp.GtpHostViewModel.Companion.INSTALLATION_QUERY_PROCESS_SUFFIX
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import org.lsposed.hiddenapibypass.HiddenApiBypass
import timber.log.Timber

class App : Application() {
    private var containerChild = false
    private var hostMain = false

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        val process = Application.getProcessName()
        val host = base.packageName
        // The read-only launcher must not depend on container resources, even during attach.
        if (process == host + INSTALLATION_QUERY_PROCESS_SUFFIX) return
        hostMain = process == host
        containerChild = ContainerProcesses.needsEarlyAttach(
            host, process, base.getString(com.hello.sandbox.R.string.black_box_service_name), ProxyManifest.FREE_COUNT,
        )
        if (containerChild) VirtualContainerBootstrap.attach(base)
    }

    override fun onCreate() {
        super.onCreate()
        if (containerChild) VirtualContainerBootstrap.ensureStarted(this)
        if (!hostMain) return
        CrashHandler.init()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            HiddenApiBypass.addHiddenApiExemptions("")
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            MonetCompat.setup(this)
            MonetCompat.enablePaletteCompat()
            MonetCompat.getInstance().updateMonetColors()
        }

        if (AppConfig.isLogEnabled) {
            Timber.plant(object : Timber.DebugTree() {
                override fun createStackElementTag(element: StackTraceElement) = super.createStackElementTag(element)
                    ?.substringBefore('$')
                    ?.take(23)
            })
        }

        startKoin {
            // Koin Android Logger
            androidLogger()
            // Koin Android Context
            androidContext(this@App)
            // use modules
            modules(appModules)
        }
        Thread({
            try { GtpPackStore.get(this).syncXposedConfig() }
            catch (error: Exception) { Timber.w(error, "直连配置同步失败") }
        }, "gtp-direct-grants").start()


    }
}
