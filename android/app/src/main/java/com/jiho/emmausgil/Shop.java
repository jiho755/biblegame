package com.jiho.emmausgil;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.android.billingclient.api.AcknowledgePurchaseParams;
import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingFlowParams;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.ConsumeParams;
import com.android.billingclient.api.PendingPurchasesParams;
import com.android.billingclient.api.ProductDetails;
import com.android.billingclient.api.Purchase;
import com.android.billingclient.api.QueryProductDetailsParams;
import com.android.billingclient.api.QueryPurchasesParams;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 구글 플레이 결제. no_ads는 한 번 사면 계속 가지고, support_*는 살 때마다 쓰고 또 살 수 있다.
 * 값은 Play Console에 적은 대로 구글이 알려 준다. 산 것은 앱을 열 때마다 구글에서 다시 확인한다.
 */
final class Shop {
    static final String NO_ADS = "no_ads";
    private static final String[] IDS = {NO_ADS, "support_small", "support_medium", "support_large"};

    private final Activity activity;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final BillingClient client;
    private final Consumer<String> tell;
    private final Map<String, ProductDetails> items = new HashMap<>();
    private int failed;
    private String code = "";

    /** tell에는 "update"(값이나 가진 것이 바뀜), "cancel", "pending", "fail"이 온다. */
    Shop(Activity activity, Consumer<String> tell) {
        this.activity = activity;
        this.tell = tell;
        prefs = activity.getSharedPreferences("shop", Context.MODE_PRIVATE);
        client = BillingClient.newBuilder(activity.getApplicationContext())
                .setListener((r, list) -> main.post(() -> bought(r, list)))
                .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
                .enableAutoServiceReconnection()
                .build();
        client.startConnection(new BillingClientStateListener() {
            @Override
            public void onBillingSetupFinished(BillingResult r) {
                if (ok(r)) main.post(Shop.this::refresh);
            }

            @Override
            public void onBillingServiceDisconnected() {
                // 다음에 부를 때 저절로 다시 이어진다
            }
        });
    }

    private static boolean ok(BillingResult r) {
        return r.getResponseCode() == BillingClient.BillingResponseCode.OK;
    }

    boolean noAds() {
        return prefs.getBoolean(NO_ADS, false);
    }

    /** 파는 물건의 값과 이미 산 것을 다시 묻는다. */
    void refresh() {
        if (items.size() < IDS.length) {
            List<QueryProductDetailsParams.Product> ask = new ArrayList<>();
            for (String id : IDS) {
                ask.add(QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(id).setProductType(BillingClient.ProductType.INAPP).build());
            }
            client.queryProductDetailsAsync(
                    QueryProductDetailsParams.newBuilder().setProductList(ask).build(),
                    (r, found) -> main.post(() -> {
                        if (!ok(r)) {
                            // 잠깐 끊긴 것이면 스스로 다시 묻는다: 2, 4, 8, 16, 32초 뒤
                            code = "P" + r.getResponseCode();
                            if (failed < 5) main.postDelayed(this::refresh, 2000L << failed++);
                            return;
                        }
                        failed = 0;
                        code = found.getUnfetchedProductList().isEmpty() ? ""
                                : "U" + found.getUnfetchedProductList().get(0).getStatusCode();
                        for (ProductDetails d : found.getProductDetailsList()) items.put(d.getProductId(), d);
                        tell.accept("update");
                    }));
        }
        client.queryPurchasesAsync(
                QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build(),
                (r, list) -> main.post(() -> {
                    if (!ok(r)) return;
                    boolean has = false;
                    for (Purchase p : list) {
                        has |= p.getProducts().contains(NO_ADS)
                                && p.getPurchaseState() == Purchase.PurchaseState.PURCHASED;
                        accept(p);
                    }
                    // 환불했으면 되돌린다
                    if (has != noAds()) {
                        prefs.edit().putBoolean(NO_ADS, has).apply();
                        tell.accept("update");
                    }
                }));
    }

    void buy(String id) {
        ProductDetails d = items.get(id);
        ProductDetails.OneTimePurchaseOfferDetails o = d == null ? null : d.getOneTimePurchaseOfferDetails();
        if (o == null) {
            refresh();
            tell.accept("fail");
            return;
        }
        BillingFlowParams.ProductDetailsParams.Builder b =
                BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(d);
        String token = o.getOfferToken();
        if (token != null && !token.isEmpty()) b.setOfferToken(token);
        BillingResult r = client.launchBillingFlow(activity,
                BillingFlowParams.newBuilder().setProductDetailsParamsList(List.of(b.build())).build());
        if (!ok(r)) tell.accept("fail");
    }

    private void bought(BillingResult r, List<Purchase> list) {
        int code = r.getResponseCode();
        if (ok(r) && list != null) {
            for (Purchase p : list) accept(p);
        } else if (code == BillingClient.BillingResponseCode.USER_CANCELED) {
            tell.accept("cancel");
        } else if (code == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
            refresh();
        } else {
            tell.accept("fail");
        }
    }

    /** 돈이 치러진 것만 준다. 사흘 안에 확인했다고 알리지 않으면 구글이 환불한다. */
    private void accept(Purchase p) {
        if (p.getPurchaseState() == Purchase.PurchaseState.PENDING) {
            tell.accept("pending");
            return;
        }
        if (p.getPurchaseState() != Purchase.PurchaseState.PURCHASED) return;
        if (p.getProducts().contains(NO_ADS)) {
            if (!noAds()) {
                prefs.edit().putBoolean(NO_ADS, true).apply();
                tell.accept("update");
            }
            if (!p.isAcknowledged()) {
                client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder()
                        .setPurchaseToken(p.getPurchaseToken()).build(), x -> { });
            }
            return;
        }
        client.consumeAsync(ConsumeParams.newBuilder().setPurchaseToken(p.getPurchaseToken()).build(),
                (x, token) -> {
                    if (ok(x)) main.post(() -> {
                        // 게임이 받아 갈 때까지 적어 둔다. 도중에 앱이 꺼져도 잃지 않는다
                        StringBuilder s = new StringBuilder(prefs.getString("thanks", ""));
                        for (String id : p.getProducts()) {
                            for (int i = 0; i < Math.max(1, p.getQuantity()); i++) s.append(id).append(' ');
                        }
                        prefs.edit().putString("thanks", s.toString()).apply();
                        tell.accept("update");
                    });
                });
    }

    /** 고마움의 포도송이를 줄 후원 목록. 한 번 주면 비운다. */
    synchronized String takeThanks() {
        String s = prefs.getString("thanks", "").trim();
        if (!s.isEmpty()) prefs.edit().remove("thanks").commit();
        return s;
    }

    String json() {
        JSONObject o = new JSONObject();
        JSONObject price = new JSONObject();
        try {
            for (Map.Entry<String, ProductDetails> e : new HashMap<>(items).entrySet()) {
                ProductDetails.OneTimePurchaseOfferDetails d = e.getValue().getOneTimePurchaseOfferDetails();
                if (d != null) price.put(e.getKey(), d.getFormattedPrice());
            }
            o.put("noads", noAds()).put("price", price).put("code", code);
        } catch (JSONException e) {
            return "{\"noads\":false,\"price\":{}}";
        }
        return o.toString();
    }

    void close() {
        main.removeCallbacksAndMessages(null);
        client.endConnection();
    }
}
