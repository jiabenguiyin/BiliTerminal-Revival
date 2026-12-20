package com.RobinNotBad.BiliClient.service;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.os.RemoteException;
import android.os.ResultReceiver;
import android.os.SystemClock;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.util.CachedVideoMuxer;
import com.RobinNotBad.BiliClient.util.VideoStorageUtil;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** The bound worker can only write an unpublished temporary file. The download service owns the commit. */
public final class CacheMuxService extends Service {
    private static final int PROGRESS = 1, DONE = 2, FAILED = 3;
    private static final long IDLE_MS = 30000L;
    private volatile String active;

    public static final class StalledException extends IOException {
        private StalledException() { super("Mux worker stopped making progress"); }
    }

    @Override public IBinder onBind(Intent intent) {
        ResultReceiver reply = intent.getParcelableExtra("reply");
        String job = intent.getAction();
        if (reply == null || job == null || active != null || !BiliTerminal.isCacheMuxProcess()) {
            if (reply != null) reply.send(FAILED, Bundle.EMPTY);
            return new Binder();
        }
        active = job;
        new Thread(() -> {
            int result = FAILED;
            Bundle details = new Bundle();
            try {
                VideoStorageUtil.Node video = VideoStorageUtil.fromLocator(this, intent.getStringExtra("video"));
                VideoStorageUtil.Node audio = VideoStorageUtil.fromLocator(this, intent.getStringExtra("audio"));
                File output = new File(intent.getStringExtra("output"));
                if (video == null || audio == null || !output.isFile()) throw new IOException("Missing mux input");
                CachedVideoMuxer.writeTemporary(this, output, video, audio,
                        intent.getBooleanExtra("portable", false), new Reporter(reply));
                result = DONE;
            } catch (IOException | RuntimeException | LinkageError error) {
                details.putString("reason", error.getClass().getSimpleName());
            } finally {
                active = null;
                reply.send(result, details);
            }
        }, "offline-mux").start();
        return new Binder();
    }

    @Override public boolean onUnbind(Intent intent) {
        // MediaExtractor, MediaMuxer and some ROMs' file providers can block inside
        // native calls that ignore Thread.interrupt(). Only this private process may exit.
        String job = active;
        if (job != null && job.equals(intent.getAction()) && BiliTerminal.isCacheMuxProcess()) {
            Process.killProcess(Process.myPid());
        }
        return false;
    }

    private static final class Reporter implements CachedVideoMuxer.Progress {
        private final ResultReceiver reply;
        private long lastReport;
        private boolean reportedEnd;

        Reporter(ResultReceiver reply) { this.reply = reply; }

        @Override public void onStage(String stage) {
            Bundle data = new Bundle();
            data.putString("stage", stage);
            reply.send(PROGRESS, data);
            lastReport = 0;
        }

        @Override public void onProgress(float value) {
            long now = SystemClock.elapsedRealtime();
            boolean end = value >= 0.9999f;
            if (lastReport != 0 && now - lastReport < 250 && (!end || reportedEnd)) return;
            reportedEnd = end;
            lastReport = now;
            Bundle data = new Bundle();
            data.putFloat("progress", value);
            reply.send(PROGRESS, data);
        }
    }

    private static final class Connection extends ResultReceiver implements ServiceConnection {
        final LinkedBlockingQueue<Bundle> events = new LinkedBlockingQueue<>();
        final CountDownLatch disconnected = new CountDownLatch(1);
        volatile IBinder remote;

        Connection() { super(null); }

        @Override protected void onReceiveResult(int result, Bundle data) {
            Bundle event = new Bundle(data);
            event.putInt("result", result);
            events.offer(event);
        }

        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            remote = service;
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            disconnected.countDown();
            onReceiveResult(FAILED, Bundle.EMPTY);
        }
    }

    public static boolean run(Context context, File output, VideoStorageUtil.Node video, VideoStorageUtil.Node audio,
                              boolean portable, CachedVideoMuxer.Cancellation cancel,
                              CachedVideoMuxer.Progress progress) throws IOException {
        Connection connection = new Connection();
        Intent intent = new Intent(context, CacheMuxService.class).setAction(output.getName())
                .putExtra("output", output.getAbsolutePath()).putExtra("portable", portable)
                .putExtra("video", video.getLocator()).putExtra("audio", audio.getLocator())
                .putExtra("reply", connection);
        if (!context.bindService(intent, connection, BIND_AUTO_CREATE)) throw new IOException("Cannot bind mux worker");
        boolean finished = false;
        try {
            long lastChange = SystemClock.elapsedRealtime();
            while (!cancel.shouldStop()) {
                Bundle event = connection.events.poll(100, TimeUnit.MILLISECONDS);
                long now = SystemClock.elapsedRealtime();
                if (event == null) {
                    if (now - lastChange >= IDLE_MS) throw new StalledException();
                    continue;
                }
                lastChange = now;
                int result = event.getInt("result");
                if (result == PROGRESS) {
                    if (event.containsKey("stage")) progress.onStage(event.getString("stage"));
                    else progress.onProgress(event.getFloat("progress"));
                    continue;
                }
                finished = true;
                if (result != DONE) throw new IOException("Mux worker failed: " + event.getString("reason", "disconnected"));
                return !cancel.shouldStop();
            }
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Mux interrupted", interrupted);
        } finally {
            IBinder remote = finished ? null : connection.remote;
            if (remote != null) {
                try { remote.linkToDeath(connection.disconnected::countDown, 0); }
                catch (RemoteException dead) { connection.disconnected.countDown(); }
            }
            context.unbindService(connection);
            if (remote != null) {
                try { connection.disconnected.await(1200, TimeUnit.MILLISECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
        }
    }
}
