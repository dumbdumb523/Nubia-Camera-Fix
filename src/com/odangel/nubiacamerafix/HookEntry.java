package com.odangel.nubiacamerafix;

import android.app.AndroidAppHelper;
import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;

import java.util.HashSet;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * Runs inside com.android.systemui.
 *
 * Stock SystemUI already knows how to draw the under-display-camera "black
 * circle". It only needs Settings.System.front_camera_work to become non-zero
 * while the front camera is in use. system_server normally does that in
 * CameraServiceProxyZteHook, but that path is gated by
 * ro.camera.notify_dripdisplay. This module watches camera availability from
 * inside SystemUI and writes the same switch, so it does not depend on a
 * foreground app service.
 */
public final class HookEntry implements IXposedHookLoadPackage {
    private static final String TAG = "NubiaCameraFix";
    private static final String SYSTEMUI_PACKAGE = "com.android.systemui";
    private static final String KEY_WORK = "front_camera_work";
    private static final String KEY_WAY = "screen_top_area_way_switch_key";

    private static boolean initialized = false;
    private static Context appContext;
    private static HandlerThread workerThread;
    private static Handler worker;
    private static CameraManager cameraManager;
    private static final Set<String> frontIds = new HashSet<>();
    private static final Set<String> activeFront = new HashSet<>();
    private static boolean currentActive = false;
    private static boolean managedWork = false;
    private static boolean changedWay = false;
    private static int previousWay = 0;

    @Override
    public void handleLoadPackage(LoadPackageParam lpparam) throws Throwable {
        if (!SYSTEMUI_PACKAGE.equals(lpparam.packageName)) {
            return;
        }
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.systemui.SystemUIApplication",
                    lpparam.classLoader,
                    "onCreate",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                initialize((Context) param.thisObject);
                            } catch (Throwable t) {
                                log("initialize from SystemUIApplication failed", t);
                            }
                        }
                    });
        } catch (Throwable t) {
            log("hook SystemUIApplication failed", t);
        }

        // Fallback for the feature object; useful if SystemUIApplication's
        // onCreate has already run before the module is injected.
        try {
            XposedHelpers.findAndHookMethod(
                    "com.zte.feature.fake.FakeNotchFeature",
                    lpparam.classLoader,
                    "onSystemUiReady",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                initialize(AndroidAppHelper.currentApplication());
                            } catch (Throwable t) {
                                log("initialize from FakeNotchFeature failed", t);
                            }
                        }
                    });
        } catch (Throwable ignored) {
            // The feature class is optional for this module.
        }
    }

    private static synchronized void initialize(Context context) {
        if (initialized || context == null) {
            return;
        }
        initialized = true;
        appContext = context.getApplicationContext();
        workerThread = new HandlerThread("NubiaCameraFix");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        worker.postDelayed(new Runnable() {
            @Override
            public void run() {
                startWatching();
            }
        }, 1000);
    }

    private static void startWatching() {
        try {
            cameraManager = (CameraManager) appContext.getSystemService(Context.CAMERA_SERVICE);
            if (cameraManager == null) {
                log("CameraManager is null");
                return;
            }
            Set<String> found = new HashSet<>();
            String[] ids = null;
            try {
                ids = cameraManager.getCameraIdList();
                for (String id : ids) {
                    try {
                        CameraCharacteristics c = cameraManager.getCameraCharacteristics(id);
                        Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                        if (facing != null
                                && facing == CameraCharacteristics.LENS_FACING_FRONT) {
                            found.add(id);
                        }
                    } catch (Throwable t) {
                        log("read camera " + id + " failed", t);
                    }
                }
            } catch (Throwable t) {
                log("getCameraIdList failed", t);
            }
            if (found.isEmpty()) {
                if (ids != null) {
                    for (String id : ids) {
                        if ("1".equals(id)) {
                            found.add(id);
                        }
                    }
                } else {
                    found.add("1");
                }
            }
            if (found.isEmpty()) {
                log("no front camera found");
                return;
            }
            frontIds.clear();
            frontIds.addAll(found);
            cameraManager.registerAvailabilityCallback(
                    new CameraManager.AvailabilityCallback() {
                        @Override
                        public void onCameraAvailable(String cameraId) {
                            handleAvailability(cameraId, true);
                        }

                        @Override
                        public void onCameraUnavailable(String cameraId) {
                            handleAvailability(cameraId, false);
                        }
                    },
                    worker);
            log("camera watching started, frontIds=" + frontIds);
        } catch (Throwable t) {
            log("startWatching failed", t);
        }
    }

    private static void handleAvailability(String cameraId, boolean available) {
        if (cameraId == null || !frontIds.contains(cameraId)) {
            return;
        }
        boolean changed = available ? activeFront.remove(cameraId) : activeFront.add(cameraId);
        if (!changed) {
            return;
        }
        boolean active = !activeFront.isEmpty();
        if (active == currentActive) {
            return;
        }
        currentActive = active;
        applyState(active);
    }

    private static void applyState(boolean active) {
        if (active) {
            // The native black circle is only used when the top area style is
            // the black-circle style. Temporarily force it while the front
            // camera is active, then restore it afterwards.
            try {
                int way = Settings.System.getInt(
                        appContext.getContentResolver(), KEY_WAY, 0);
                if (way > 0) {
                    boolean ok = Settings.System.putInt(
                            appContext.getContentResolver(), KEY_WAY, 0);
                    if (ok) {
                        previousWay = way;
                        changedWay = true;
                    }
                    log("front camera active, forced top area style to black circle -> " + ok);
                }
            } catch (Throwable t) {
                log("change top area style failed", t);
            }

            try {
                int work = Settings.System.getInt(
                        appContext.getContentResolver(), KEY_WORK, 0);
                if (work <= 0) {
                    boolean ok = Settings.System.putInt(
                            appContext.getContentResolver(), KEY_WORK, 1);
                    if (ok) {
                        managedWork = true;
                    }
                    log("front camera active, write front_camera_work=1 -> " + ok);
                } else {
                    log("front camera active, stock already wrote front_camera_work=" + work);
                }
            } catch (Throwable t) {
                log("write front_camera_work=1 failed", t);
            }
        } else {
            if (managedWork) {
                try {
                    boolean ok = Settings.System.putInt(
                            appContext.getContentResolver(), KEY_WORK, 0);
                    log("front camera closed, cleared front_camera_work -> " + ok);
                    if (ok) {
                        managedWork = false;
                    }
                } catch (Throwable t) {
                    log("clear front_camera_work failed", t);
                }
            }
            if (changedWay) {
                try {
                    boolean ok = Settings.System.putInt(
                            appContext.getContentResolver(), KEY_WAY, previousWay);
                    log("front camera closed, restored top area style to "
                            + previousWay + " -> " + ok);
                    if (ok) {
                        changedWay = false;
                    }
                } catch (Throwable t) {
                    log("restore top area style failed", t);
                }
            }
        }
    }

    private static void log(String message) {
        XposedBridge.log(TAG + ": " + message);
    }

    private static void log(String message, Throwable t) {
        XposedBridge.log(TAG + ": " + message + " : " + t);
    }
}
