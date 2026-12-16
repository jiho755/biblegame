package com.jiho.emmausgil;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.google.android.libraries.ads.mobile.sdk.MobileAds;
import com.google.android.libraries.ads.mobile.sdk.common.AdLoadCallback;
import com.google.android.libraries.ads.mobile.sdk.common.AdRequest;
import com.google.android.libraries.ads.mobile.sdk.common.FullScreenContentError;
import com.google.android.libraries.ads.mobile.sdk.common.LoadAdError;
import com.google.android.libraries.ads.mobile.sdk.common.RequestConfiguration;
import com.google.android.libraries.ads.mobile.sdk.initialization.InitializationConfig;
import com.google.android.libraries.ads.mobile.sdk.rewarded.RewardedAd;
import com.google.android.libraries.ads.mobile.sdk.rewarded.RewardedAdEventCallback;

import java.util.function.Consumer;

/**
 * 힌트를 받는 보상형 광고. 힌트가 거의 떨어졌을 때 처음으로 광고 도구를 켠다.
 * 전체 이용가 광고만, 맞춤형이 아닌 광고로 요청한다. 결과는 "ok"(끝까지 봄), "no"(중간에 닫음), "fail"(광고 없음).
 */
final class Ads {
    private static final long FRESH = 50 * 60_000L;
    private static final long WAIT = 12_000L;

    private final Activity activity;
    private final String app;
    private final String unit;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable late = () -> finish("fail");
    private boolean started;
    private boolean ready;
    private boolean loading;
    private RewardedAd ad;
    private long loadedAt;
    private boolean earned;
    private Consumer<String> waiting;

    Ads(Activity activity, String app, String unit) {
        this.activity = activity;
        this.app = app;
        this.unit = unit;
    }

    boolean available() {
        return !unit.isEmpty();
    }

    void prepare() {
        if (!available() || loading) return;
        if (ad != null && SystemClock.elapsedRealtime() - loadedAt < FRESH) return;
        ad = null;
        if (!started) {
            started = true;
            RequestConfiguration rc = new RequestConfiguration.Builder()
                    .setMaxAdContentRating(RequestConfiguration.MaxAdContentRating.MAX_AD_CONTENT_RATING_G)
                    .setPublisherPrivacyPersonalizationState(
                            RequestConfiguration.PublisherPrivacyPersonalizationState.DISABLED)
                    .build();
            InitializationConfig config = new InitializationConfig.Builder(app)
                    .setRequestConfiguration(rc).build();
            new Thread(() -> MobileAds.initialize(activity.getApplicationContext(), config,
                    status -> main.post(() -> {
                        ready = true;
                        load();
                    }))).start();
        } else if (ready) {
            load();
        }
    }

    private void load() {
        if (loading || ad != null) return;
        loading = true;
        RewardedAd.load(new AdRequest.Builder(unit).build(), new AdLoadCallback<RewardedAd>() {
            @Override
            public void onAdLoaded(RewardedAd a) {
                main.post(() -> {
                    loading = false;
                    ad = a;
                    loadedAt = SystemClock.elapsedRealtime();
                    if (waiting != null) present();
                });
            }

            @Override
            public void onAdFailedToLoad(LoadAdError e) {
                main.post(() -> {
                    loading = false;
                    finish("fail");
                });
            }
        });
    }

    /** 광고를 보여 준다. 아직 받는 중이면 잠시 기다린다. */
    void show(Consumer<String> done) {
        if (waiting != null) return;
        waiting = done;
        if (!available()) {
            finish("fail");
            return;
        }
        prepare();
        if (ad != null) present();
        else main.postDelayed(late, WAIT);
    }

    private void present() {
        main.removeCallbacks(late);
        if (activity.isFinishing() || activity.isDestroyed()) return;
        RewardedAd a = ad;
        ad = null;
        earned = false;
        a.setAdEventCallback(new RewardedAdEventCallback() {
            @Override
            public void onAdDismissedFullScreenContent() {
                main.post(() -> {
                    finish(earned ? "ok" : "no");
                    prepare();
                });
            }

            @Override
            public void onAdFailedToShowFullScreenContent(FullScreenContentError e) {
                main.post(() -> finish("fail"));
            }
        });
        a.show(activity, item -> main.post(() -> earned = true));
    }

    private void finish(String result) {
        main.removeCallbacks(late);
        Consumer<String> w = waiting;
        waiting = null;
        if (w != null) w.accept(result);
    }
}
