package com.github.ghmxr.apkextractor.tasks;


import androidx.annotation.NonNull;

import com.github.ghmxr.apkextractor.Global;
import com.github.ghmxr.apkextractor.MyApplication;
import com.github.ghmxr.apkextractor.items.AppItem;
import com.github.ghmxr.apkextractor.utils.CommonUtil;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Vector;
import java.util.concurrent.ConcurrentHashMap;

public class GetDataObbTask extends Thread {

    private static final ConcurrentHashMap<String, DataObbSizeInfo> cache_data_obb_size = new ConcurrentHashMap<>();

    public static class DataObbSizeInfo {
        public static final long ABSENT = -2L;
        public static final long UNKNOWN = -1L;
        public final long data;
        public final long obb;

        public DataObbSizeInfo(long data, long obb) {
            this.data = data;
            this.obb = obb;
        }
    }

    private final List<AppItem> list = new Vector<>();
    private boolean isInterrupted = false;
    private final DataObbSizeGetCallback callback;

    public interface DataObbSizeGetCallback {
        void onDataObbSizeGet(List<AppItem> containsData, List<AppItem> containsObb, Map<AppItem, DataObbSizeInfo> mapInfo, DataObbSizeInfo dataObbSizeInfo);
    }

    public GetDataObbTask(List<AppItem> appItems, DataObbSizeGetCallback callback) {
        this.callback = callback;
        if (appItems != null) {
            list.addAll(appItems);
        }
    }

    public GetDataObbTask(@NonNull AppItem appItem, DataObbSizeGetCallback callback) {
        this.callback = callback;
        list.add(appItem);
    }

    @Override
    public void run() {
        super.run();
        long data = DataObbSizeInfo.ABSENT, obb = DataObbSizeInfo.ABSENT;
        final ArrayList<AppItem> containsDataCollection = new ArrayList<>();
        final ArrayList<AppItem> containsObbCollection = new ArrayList<>();
        final HashMap<AppItem, DataObbSizeInfo> hashMap = new HashMap<>();
        for (AppItem item : list) {
            if (isInterrupted) return;
            DataObbSizeInfo dataObbSizeInfo = getDataObbSizeInfo(item);
            cache_data_obb_size.put(item.getPackageName(), dataObbSizeInfo);
            hashMap.put(item, dataObbSizeInfo);
            if (dataObbSizeInfo.data != DataObbSizeInfo.ABSENT) {
                containsDataCollection.add(item);
            }
            if (dataObbSizeInfo.obb != DataObbSizeInfo.ABSENT) {
                containsObbCollection.add(item);
            }
            data = combinedSize(data, dataObbSizeInfo.data);
            obb = combinedSize(obb, dataObbSizeInfo.obb);
        }
        final DataObbSizeInfo info = new DataObbSizeInfo(data, obb);
        if (!isInterrupted) Global.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (callback != null) {
                    callback.onDataObbSizeGet(containsDataCollection, containsObbCollection, hashMap, info);
                }
            }
        });
    }

    public void setInterrupted() {
        isInterrupted = true;
    }

    public static void clearDataObbSizeCache() {
        cache_data_obb_size.clear();
    }

    public static boolean removeDataObbSizeCache(String packageName) {
        return CommonUtil.removeKeyFromMapIgnoreCase(cache_data_obb_size, packageName);
    }

    static long combinedSize(long first, long second) {
        if (first == DataObbSizeInfo.ABSENT) return second;
        if (second == DataObbSizeInfo.ABSENT) return first;
        if (first < 0 || second < 0 || second > Long.MAX_VALUE - first) return DataObbSizeInfo.UNKNOWN;
        return first + second;
    }

    static DataObbSizeInfo cachedSize(String packageName) {
        return cache_data_obb_size.get(packageName);
    }

    private DataObbSizeInfo getDataObbSizeInfo(AppItem item) {
        return new DataObbSizeInfo(inspect(item, true), inspect(item, false));
    }

    private static long inspect(AppItem item, boolean data) {
        try {
            ZipBackup.Source source = ExportTask.findExtraSource(MyApplication.getApplication(), item.getPackageName(), data);
            return source == null ? DataObbSizeInfo.ABSENT : ZipBackup.estimateSize(source);
        } catch (IOException | RuntimeException e) {
            // 不能把目录不可读或查询不完整当作没有数据。
            return DataObbSizeInfo.UNKNOWN;
        }
    }
}
