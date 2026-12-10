package com.magpie.android;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** 方案 A：JobScheduler 定时自检（15 分钟，持久化）。 */
public final class ReviveJobService extends JobService {
    @Override
    public boolean onStartJob(final JobParameters params) {
        new Thread(() -> {
            try {
                AutoRevive.checkAndRevive(this);
            } catch (Throwable ignored) {
            }
            jobFinished(params, false);
        }, "revive-job").start();
        return true; // 有后台工作
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
