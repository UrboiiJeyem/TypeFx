package com.jeyemz.typefx;

import android.app.Application;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/** Receives the connection to LSPosed so the settings screen can send values to hooked apps. */
public class App extends Application implements XposedServiceHelper.OnServiceListener {

    @Override
    public void onCreate() {
        super.onCreate();
        XposedServiceHelper.registerListener(this);
    }

    @Override
    public void onServiceBind(XposedService service) {
        Store.onService(service);
    }

    @Override
    public void onServiceDied(XposedService service) {
        Store.onService(null);
    }
}
