package com.lagradost.cloudstream3.plugins;

import android.content.Context;
import android.content.res.Resources;

import kotlin.Unit;
import kotlin.jvm.functions.Function1;

/**
 * Binary-compatible Android extension base class for CloudStream v4.9.1 plugins.
 * Kept intentionally small: Ultimate Player owns its UI and player, not the
 * CloudStream application shell.
 */
public abstract class Plugin extends BasePlugin {
    private Resources resources;
    private Function1<? super Context, Unit> openSettings;

    public Plugin() {
        super();
    }

    public void load(Context context) throws Throwable {
        load();
    }

    public Resources getResources() {
        return resources;
    }

    public void setResources(Resources resources) {
        this.resources = resources;
    }

    public Function1<? super Context, Unit> getOpenSettings() {
        return openSettings;
    }

    public void setOpenSettings(Function1<? super Context, Unit> openSettings) {
        this.openSettings = openSettings;
    }
}
