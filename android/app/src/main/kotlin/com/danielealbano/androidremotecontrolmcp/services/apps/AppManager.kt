package com.danielealbano.androidremotecontrolmcp.services.apps

import com.danielealbano.androidremotecontrolmcp.data.model.AppFilter
import com.danielealbano.androidremotecontrolmcp.data.model.AppInfo

/**
 * Manages application lifecycle operations: listing, launching, and closing apps.
 */
interface AppManager {
    /**
     * Lists installed applications with optional filtering.
     *
     * @param filter Filter by app type (ALL, USER, SYSTEM).
     * @param nameQuery Optional case-insensitive substring to filter by app name.
     * @return List of matching [AppInfo] entries sorted by name.
     */
    suspend fun listInstalledApps(
        filter: AppFilter = AppFilter.ALL,
        nameQuery: String? = null,
    ): List<AppInfo>

    /**
     * Launches an application by its package ID.
     *
     * @param packageId The application package name (e.g., "com.example.app").
     * @return [Result.success] if the app was launched, [Result.failure] if not found
     *         or the app has no launchable activity.
     */
    suspend fun openApp(packageId: String): Result<Unit>

    /**
     * Requests background-process termination where Android permits it.
     *
     * Uses [android.app.ActivityManager.killBackgroundProcesses].
     * Android 14/API 34 and later permit requests only for this app's own package.
     * On older supported versions, Android decides which background processes to stop;
     * completing the request does not verify that the target app closed.
     *
     * @param packageId The application package name.
     * @return [Result.success] when the request was issued, or [Result.failure] when unsupported.
     */
    suspend fun closeApp(packageId: String): Result<Unit>
}
