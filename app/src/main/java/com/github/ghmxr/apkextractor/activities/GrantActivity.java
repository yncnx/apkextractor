package com.github.ghmxr.apkextractor.activities;

import android.content.DialogInterface;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.github.ghmxr.apkextractor.Global;
import com.github.ghmxr.apkextractor.R;
import com.github.ghmxr.apkextractor.tasks.GetDataObbTask;
import com.github.ghmxr.apkextractor.utils.DataObbAccess;

public class GrantActivity extends BaseActivity {
    @Override
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        setContentView(R.layout.activity_grant);

        try {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        } catch (Exception e) {
            e.printStackTrace();
        }

        setTitle(getResources().getString(R.string.activity_settings_grant));

//        refreshPermissionStatus();

        findViewById(R.id.grant_data).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Build.VERSION.SDK_INT < Global.USE_DOCUMENT_FILE_SDK_VERSION) {
                    showAttentionDialog(R.string.dialog_grant_attention_title, R.string.dialog_grant_no_need, new Runnable() {
                        @Override
                        public void run() {
                            jumpToGrantPage(0);
                        }
                    });
                    return;
                }
                showAttentionDialog(R.string.dialog_grant_attention_title, R.string.dialog_grant_attention_data, new Runnable() {
                    @Override
                    public void run() {
                        jumpToGrantPage(0);
                    }
                });
            }
        });

        findViewById(R.id.grant_obb).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Build.VERSION.SDK_INT < Global.USE_DOCUMENT_FILE_SDK_VERSION) {
                    showAttentionDialog(R.string.dialog_grant_attention_title, R.string.dialog_grant_no_need, new Runnable() {
                        @Override
                        public void run() {
                            jumpToGrantPage(1);
                        }
                    });
                    return;
                }
                showAttentionDialog(R.string.dialog_grant_attention_title, R.string.dialog_grant_attention_obb, new Runnable() {
                    @Override
                    public void run() {
                        jumpToGrantPage(1);
                    }
                });
            }
        });

        if (Build.VERSION.SDK_INT >= Global.USE_STANDALONE_DOCUMENT_FILE_PERMISSION) {
            findViewById(R.id.grant_data).setEnabled(false);
            findViewById(R.id.grant_obb).setEnabled(false);
            new AlertDialog.Builder(this).setTitle(getResources().getString(R.string.dialog_grant_attention_title))
                    .setMessage(getResources().getString(R.string.dialog_grant_higher_api))
                    .setPositiveButton(getResources().getString(R.string.action_confirm), new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {

                        }
                    }).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPermissionStatus();
    }

    private void refreshPermissionStatus() {
        ((TextView) findViewById(R.id.grant_data_value)).setText(getResources().getString(grantStatus(true)));
        ((TextView) findViewById(R.id.grant_obb_value)).setText(getResources().getString(grantStatus(false)));
    }

    private int grantStatus(boolean data) {
        if (Build.VERSION.SDK_INT >= Global.USE_STANDALONE_DOCUMENT_FILE_PERMISSION) return R.string.data_obb_each_package;
        return DataObbAccess.hasGrant(this, DataObbAccess.restoreTreeId(data, null), true)
                ? R.string.permission_granted : R.string.permission_denied;
    }

    private void showAttentionDialog(int titleResId, int contentMessageId, final Runnable action_confirm) {
        new AlertDialog.Builder(GrantActivity.this).setTitle(getResources().getString(titleResId))
                .setMessage(getResources().getString(contentMessageId))
                .setPositiveButton(getResources().getString(R.string.action_confirm), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (action_confirm != null) {
                            action_confirm.run();
                        }
                    }
                })
                .setNegativeButton(getResources().getString(R.string.action_cancel), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {

                    }
                })
                .show();
    }

    private void jumpToGrantPage(int requestCode) {
        if (Build.VERSION.SDK_INT >= Global.USE_STANDALONE_DOCUMENT_FILE_PERMISSION) return;
        DataObbAccess.requestTree(this, requestCode, DataObbAccess.restoreTreeId(requestCode == 0, null), true);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if ((requestCode != 0 && requestCode != 1)
                || Build.VERSION.SDK_INT >= Global.USE_STANDALONE_DOCUMENT_FILE_PERMISSION) return;
        if (DataObbAccess.acceptResult(this, resultCode, data, DataObbAccess.restoreTreeId(requestCode == 0, null), true)) {
            GetDataObbTask.clearDataObbSizeCache();
        }
        refreshPermissionStatus();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            onBackPressed();
        }
        return super.onOptionsItemSelected(item);
    }
}
