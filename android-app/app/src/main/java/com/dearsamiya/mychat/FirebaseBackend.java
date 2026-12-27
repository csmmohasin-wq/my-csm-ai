package com.dearsamiya.mychat;

import android.content.Context;

import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.functions.FirebaseFunctions;

final class FirebaseBackend {
    private FirebaseBackend() { }

    static boolean initialize(Context context) {
        if (FirebaseApp.getApps(context).isEmpty()) {
            if (BuildConfig.FIREBASE_API_KEY.isEmpty()
                    || BuildConfig.FIREBASE_APP_ID.isEmpty()
                    || BuildConfig.FIREBASE_PROJECT_ID.isEmpty()) {
                return false;
            }
            FirebaseOptions options = new FirebaseOptions.Builder()
                    .setApiKey(BuildConfig.FIREBASE_API_KEY)
                    .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                    .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                    .build();
            FirebaseApp.initializeApp(context, options);
        }
        return true;
    }

    static FirebaseFunctions functions() {
        return FirebaseFunctions.getInstance();
    }
}
