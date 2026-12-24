package com.snapact.ai;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;

import androidx.core.content.ContextCompat;

public class LocationHelper {
    public static Location getBestLastLocation(Context ctx) {
        boolean fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        boolean coarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        if (!fine && !coarse) return null;

        try {
            LocationManager lm = (LocationManager) ctx.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return null;

            Location best = null;
            for (String provider : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(provider);
                if (l == null) continue;
                if (best == null || l.getTime() > best.getTime()
                        || (Math.abs(l.getTime() - best.getTime()) < 120_000L && l.getAccuracy() < best.getAccuracy())) {
                    best = l;
                }
            }
            return best;
        } catch (SecurityException e) {
            return null;
        }
    }

    public static boolean isFresh(Location loc, long maxAgeMs) {
        if (loc == null) return false;
        long age = System.currentTimeMillis() - loc.getTime();
        return age >= 0 && age <= maxAgeMs;
    }
}
