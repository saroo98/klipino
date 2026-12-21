package app.klipino.ui

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

class BackgroundSettings(private val activity:Activity) {
    companion object {
        /** Xiaomi, Redmi and POCO phones: Redmi and POCO name themselves in BRAND, with Xiaomi as the maker. */
        val xiaomi get()=listOf(Build.MANUFACTURER,Build.BRAND).any { it.lowercase() in setOf("xiaomi","redmi","poco") }
        val samsung get()=Build.MANUFACTURER.equals("samsung",true)
        /**
         * Android 14 and Samsung phones show an "Allow background usage" switch that is on while the app is still optimized;
         * the choice of Unrestricted is behind the words beside it. Xiaomi phones open their own page with No restrictions first,
         * and Android's page only when that one can't open.
         */
        val allowBackgroundUsage get()=Build.VERSION.SDK_INT>=34 || samsung
    }
    private val power get()=activity.getSystemService(PowerManager::class.java)
    /** The Shizuku apps installed here; Klipino records through one of them. Read once and passed on: each is a package-manager call. */
    fun helpers()=app.klipino.client.DaemonClient.MANAGERS.filter { activity.packageManager.getLaunchIntentForPackage(it)!=null }
    /**
     * Android exempts the Shizuku app Klipino records through from battery optimization: the only one installed, as the
     * shortcuts pick it. With two, which one is in use can't be told, so both must be. True without one, as with Sui.
     */
    private fun helperExempt(helpers:List<String>)=helpers.all { power.isIgnoringBatteryOptimizations(it) }
    fun status(helpers:List<String> =helpers()):String {
        val exempt=power.isIgnoringBatteryOptimizations(activity.packageName)
        val restricted=activity.getSystemService(ActivityManager::class.java).isBackgroundRestricted
        // Both lines name their app, so neither reads as the other's.
        val helper=helpers.singleOrNull()?.let { name ->
            activity.getString(if(power.isIgnoringBatteryOptimizations(name))app.klipino.R.string.guide_helper_battery_off else app.klipino.R.string.guide_helper_battery_on,
                serviceAppName(activity))+"\n"
        }.orEmpty()
        return activity.getString(app.klipino.R.string.port_battery_status,
            activity.getString(if(exempt)app.klipino.R.string.guide_helper_battery_off else app.klipino.R.string.guide_helper_battery_on,
                activity.getString(app.klipino.R.string.app_name)),
            helper+activity.getString(if(restricted)app.klipino.R.string.port_background_restricted else app.klipino.R.string.port_background_allowed))
    }
    /** Android reports nothing that holds the app back while it is not on screen. */
    fun unrestricted()=power.isIgnoringBatteryOptimizations(activity.packageName) &&
        !activity.getSystemService(ActivityManager::class.java).isBackgroundRestricted
    /** What Android can confirm of the battery step: nothing holds back Klipino or its Shizuku app. A phone's own extra lists can't be read. */
    fun complete(helpers:List<String> =helpers())=unrestricted() && helperExempt(helpers)
    /**
     * The page with the app's battery choice. Xiaomi, Redmi and POCO phones keep "No restrictions" on a page of their own, so
     * that comes first; the undocumented AOSP action is best effort, and App info is one step short of either. Only trusted
     * system apps can handle these.
     */
    fun open(packageName:String):Boolean {
        val data=Uri.fromParts("package",packageName,null)
        return launch(batterySaver(packageName)) || launch(Intent("android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL",data)) ||
            launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,data))
    }
    private fun batterySaver(packageName:String)=Intent("miui.intent.action.HIDDEN_APPS_CONFIG_ACTIVITY").setPackage("com.miui.powerkeeper")
        .putExtra("package_name",packageName).putExtra("package_label",try {
            activity.packageManager.getApplicationInfo(packageName,0).loadLabel(activity.packageManager).toString()
        } catch (_:android.content.pm.PackageManager.NameNotFoundException) { packageName })
    fun openOptimizationList()=launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    /** Xiaomi, Redmi and POCO phones let no app start after a restart until it is allowed in this list. */
    private fun autostart()=Intent().setClassName("com.miui.securitycenter","com.miui.permcenter.autostart.AutoStartManagementActivity")
    fun hasAutostart()=resolve(autostart())!=null
    fun openAutostart()=launch(autostart())
    private fun resolve(intent:Intent)=activity.packageManager.queryIntentActivities(intent,0).firstOrNull {
        it.activityInfo.applicationInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)!=0
    }
    private fun launch(intent:Intent):Boolean {
        val resolved=resolve(intent) ?: return false
        return try {
            activity.startActivity(intent.setComponent(android.content.ComponentName(resolved.activityInfo.packageName,resolved.activityInfo.name)))
            true
        } catch (_:Exception) { false }
    }
}
