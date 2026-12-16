package com.jiho.emmausgil;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * 하루 한 번 '오늘의 걸음' 알림. 사용자가 켰을 때만 울리고, 그날 걸음을 마쳤으면 울리지 않는다.
 * 서버 없이 폰 안에서만 동작한다. 정확한 시각 권한을 쓰지 않아 몇 분 늦을 수 있다.
 */
public class Reminder extends BroadcastReceiver {
    static final String OPEN_ROAD = "road";
    private static final String RING = "com.jiho.emmausgil.RING";
    private static final String CHANNEL = "daily";
    private static final int ID = 1;

    @Override
    public void onReceive(Context c, Intent i) {
        // 폰을 껐다 켜거나, 앱이나 시간이 바뀌면 다음 알림을 다시 맞춘다
        if (RING.equals(i.getAction())) ring(c, false);
        schedule(c);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("alarm", Context.MODE_PRIVATE);
    }

    static boolean on(Context c) {
        return prefs(c).getBoolean("on", false);
    }

    /** 하루 중 몇 분째인지. 처음 값은 저녁 9시. */
    static int minute(Context c) {
        return prefs(c).getInt("minute", 21 * 60);
    }

    static void set(Context c, boolean on, int minute) {
        prefs(c).edit().putBoolean("on", on).putInt("minute", Math.floorMod(minute, 1440)).apply();
        schedule(c);
    }

    static boolean allowed(Context c) {
        return c.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    static void dismiss(Context c) {
        c.getSystemService(NotificationManager.class).cancel(ID);
    }

    static void schedule(Context c) {
        AlarmManager a = c.getSystemService(AlarmManager.class);
        PendingIntent p = PendingIntent.getBroadcast(c, 0,
                new Intent(c, Reminder.class).setAction(RING),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (on(c)) {
            a.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                    next(ZonedDateTime.now(), minute(c)).toInstant().toEpochMilli(), p);
        } else {
            a.cancel(p);
        }
    }

    static ZonedDateTime next(ZonedDateTime now, int minute) {
        LocalTime t = LocalTime.of(minute / 60, minute % 60);
        LocalDate d = now.toLocalDate();
        ZoneId z = now.getZone();
        ZonedDateTime at = ZonedDateTime.of(d, t, z);
        return at.isAfter(now) ? at : ZonedDateTime.of(d.plusDays(1), t, z);
    }

    /** now가 참이면 걸음을 마친 날에도 바로 울린다(시험용 앱에서만 부른다). */
    static void ring(Context c, boolean now) {
        if (!on(c) || !allowed(c)) return;
        int steps = 0;
        long last = 0;
        try {
            JSONObject road = new JSONObject(c.getSharedPreferences("progress", Context.MODE_PRIVATE)
                    .getString("save", "{}")).optJSONObject("road");
            if (road != null) {
                steps = road.optInt("n");
                last = road.optLong("d");
            }
        } catch (JSONException ignored) {
            // 기록을 읽지 못하면 첫 걸음 글로 알린다
        }
        if (!now && last == LocalDate.now().toEpochDay()) return;
        NotificationManager m = c.getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "오늘의 걸음 알림",
                NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("정한 시간에 하루 한 번 알려 드려요");
        m.createNotificationChannel(ch);
        Intent open = new Intent(c, MainActivity.class).putExtra(OPEN_ROAD, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        m.notify(ID, new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_note)
                .setColor(0xFF8A5A30)
                .setContentTitle("오늘의 걸음이 기다려요")
                .setContentText(text(steps))
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 1, open,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .build());
    }

    static String text(int steps) {
        if (steps == 0) return "3구절만 풀면 엠마오로 첫 걸음을 내디뎌요";
        int left = 25 - steps % 25;
        if (left == 25) return "엠마오 가는 새 길이 열렸어요. 첫 걸음을 내디뎌요";
        if (left == 1) return "한 걸음만 더 가면 엠마오에 도착해요!";
        int gift = 5 - steps % 5;
        if (gift == 1) return "오늘 걸으면 선물을 받아요. 3구절만 풀어 볼까요?";
        return "엠마오까지 " + left + "걸음 남았어요. 3구절만 풀어 볼까요?";
    }
}
