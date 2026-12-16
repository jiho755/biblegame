package com.jiho.emmausgil;

import android.app.Activity;
import android.os.CancellationSignal;

import androidx.credentials.ClearCredentialStateRequest;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.ClearCredentialException;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialException;

import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.GoogleAuthProvider;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Source;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/**
 * 구글 로그인과 기록 백업(Firebase).
 * 기록은 saves/{사용자} 문서 하나에 글자로 저장한다. 본인만 읽고 쓸 수 있게 firestore.rules에서 막는다.
 * google-services.json이 없으면 ready()가 false라 게임에 로그인 화면이 나오지 않는다.
 */
final class Backup {
    /** 결과를 게임에 알려 준다. kind는 login, pull, push, logout, erase. */
    interface Reply {
        void send(String kind, JSONObject data);
    }

    private interface Token {
        void use(AuthCredential credential);
    }

    private final Activity activity;
    private final Reply reply;
    private final String clientId;

    Backup(Activity activity, Reply reply) {
        this.activity = activity;
        this.reply = reply;
        // Firebase 설정 파일이 있을 때만 생기는 값
        int id = activity.getResources().getIdentifier(
                "default_web_client_id", "string", activity.getPackageName());
        clientId = id == 0 ? null : activity.getString(id);
    }

    boolean ready() {
        return clientId != null && !FirebaseApp.getApps(activity).isEmpty();
    }

    /** 게임이 묻는 로그인 상태. */
    String account() {
        JSONObject o = new JSONObject();
        try {
            boolean ready = ready();
            FirebaseUser u = ready ? FirebaseAuth.getInstance().getCurrentUser() : null;
            o.put("ready", ready);
            o.put("uid", u == null ? "" : u.getUid());
            o.put("email", u == null || u.getEmail() == null ? "" : u.getEmail());
        } catch (JSONException ignored) {
            // 고정된 이름만 쓰므로 일어나지 않는다
        }
        return o.toString();
    }

    void login() {
        askGoogle("login", c -> FirebaseAuth.getInstance().signInWithCredential(c)
                .addOnCompleteListener(activity, t -> answer("login", t.isSuccessful(), false)));
    }

    void logout() {
        FirebaseAuth.getInstance().signOut();
        CredentialManager.create(activity).clearCredentialStateAsync(
                new ClearCredentialStateRequest(), new CancellationSignal(), activity::runOnUiThread,
                new CredentialManagerCallback<Void, ClearCredentialException>() {
                    @Override
                    public void onResult(Void v) {
                    }

                    @Override
                    public void onError(ClearCredentialException e) {
                    }
                });
        answer("logout", true, false);
    }

    /** 백업을 지우고 계정도 지운다. 계정 삭제는 방금 로그인한 상태여야 해서 한 번 더 확인한다. */
    void erase() {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null) {
            answer("erase", false, false);
            return;
        }
        askGoogle("erase", c -> u.reauthenticate(c)
                .onSuccessTask(v -> doc(u).delete())
                .onSuccessTask(v -> u.delete())
                .addOnCompleteListener(activity, t -> answer("erase", t.isSuccessful(), false)));
    }

    /** 서버에 있는 기록을 가져온다. 인터넷이 없으면 실패로 답하고, 그동안 게임은 올리지 않는다. */
    void pull() {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null) {
            answer("pull", false, false);
            return;
        }
        doc(u).get(Source.SERVER).addOnCompleteListener(activity, t -> {
            JSONObject o = new JSONObject();
            try {
                o.put("ok", t.isSuccessful());
                String save = t.isSuccessful() ? t.getResult().getString("save") : null;
                if (save != null) o.put("save", save);
            } catch (JSONException ignored) {
                // 고정된 이름만 쓰므로 일어나지 않는다
            }
            reply.send("pull", o);
        });
    }

    void push(String save, double at) {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null || save == null || !save.startsWith("{")) return;
        Map<String, Object> m = new HashMap<>();
        m.put("save", save);
        m.put("at", (long) at);
        doc(u).set(m).addOnCompleteListener(activity, t -> answer("push", t.isSuccessful(), false));
    }

    private DocumentReference doc(FirebaseUser u) {
        return FirebaseFirestore.getInstance().collection("saves").document(u.getUid());
    }

    private void askGoogle(String kind, Token next) {
        GetCredentialRequest request = new GetCredentialRequest.Builder()
                .addCredentialOption(new GetSignInWithGoogleOption.Builder(clientId).build())
                .build();
        CredentialManager.create(activity).getCredentialAsync(
                activity, request, new CancellationSignal(), activity::runOnUiThread,
                new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                    @Override
                    public void onResult(GetCredentialResponse r) {
                        Credential c = r.getCredential();
                        if (c instanceof CustomCredential
                                && GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(c.getType())) {
                            String token = GoogleIdTokenCredential.createFrom(c.getData()).getIdToken();
                            next.use(GoogleAuthProvider.getCredential(token, null));
                        } else {
                            answer(kind, false, false);
                        }
                    }

                    @Override
                    public void onError(GetCredentialException e) {
                        answer(kind, false, e instanceof GetCredentialCancellationException);
                    }
                });
    }

    private void answer(String kind, boolean ok, boolean cancel) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", ok);
            o.put("cancel", cancel);
        } catch (JSONException ignored) {
            // 고정된 이름만 쓰므로 일어나지 않는다
        }
        reply.send(kind, o);
    }
}
