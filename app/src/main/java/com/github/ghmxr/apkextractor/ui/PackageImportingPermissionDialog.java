package com.github.ghmxr.apkextractor.ui;

import android.annotation.SuppressLint;
import android.content.DialogInterface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.github.ghmxr.apkextractor.R;
import com.github.ghmxr.apkextractor.utils.DataObbAccess;
import com.github.ghmxr.apkextractor.utils.EnvironmentUtil;
import com.github.ghmxr.apkextractor.utils.ZipFileUtil;
import com.github.ghmxr.apkextractor.utils.ZipRestorePath;

import java.util.List;

public class PackageImportingPermissionDialog extends AlertDialog {

    private final RecyclerView recyclerView;
    private final AppCompatActivity activity;
    private final ZipFileUtil.ZipFileInfo zipFileInfo;
    private ListAdapter listAdapter;
    private final GrantRequest request;

    public interface GrantRequest {
        void open(String treeId);
    }

    public PackageImportingPermissionDialog(@NonNull AppCompatActivity activity, ZipFileUtil.ZipFileInfo zipFileInfo,
                                            @NonNull GrantRequest request) {
        super(activity);
        this.activity = activity;
        this.zipFileInfo = zipFileInfo;
        this.request = request;
        setTitle(activity.getResources().getString(R.string.dialog_pack_permission_title));
        View dialogView = LayoutInflater.from(activity).inflate(R.layout.dialog_package_permission, null);
        setView(dialogView);
        recyclerView = dialogView.findViewById(R.id.pnrv);
        setButton(AlertDialog.BUTTON_POSITIVE, activity.getResources().getString(R.string.action_confirm), new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                cancel();
            }
        });
    }

    /*@Override
    protected int getContentLayoutId() {
        return R.layout.dialog_package_permission;
    }*/

    @Override
    public void show() {
        super.show();

        listAdapter = new ListAdapter(zipFileInfo);
        recyclerView.setAdapter(listAdapter);
    }

    @SuppressLint("NotifyDataSetChanged")
    public void updatePermissionDisplays() {
        if (listAdapter != null) {
            listAdapter.notifyDataSetChanged();
        } else {
            listAdapter = new ListAdapter(zipFileInfo);
            recyclerView.setAdapter(listAdapter);
        }
    }

    private class ListAdapter extends RecyclerView.Adapter<ViewHolder> {

        private final List<String> packageNames, dataPackages, obbPackages;

        public ListAdapter(ZipFileUtil.ZipFileInfo zipFileInfo) {
            this.packageNames = zipFileInfo.getResolvedPackageNames();
            this.dataPackages = zipFileInfo.getResolvedPackageNames(ZipRestorePath.Kind.DATA);
            this.obbPackages = zipFileInfo.getResolvedPackageNames(ZipRestorePath.Kind.OBB);
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup viewGroup, int i) {
            return new ViewHolder(LayoutInflater.from(viewGroup.getContext()).inflate(R.layout.item_packagename_permission, viewGroup, false));
        }

        @SuppressLint("SetTextI18n")
        @Override
        public void onBindViewHolder(@NonNull ViewHolder viewHolder, int i) {
            final String packageName = packageNames.get(i);
            final String dataTree = DataObbAccess.restoreTreeId(true, packageName);
            final String obbTree = DataObbAccess.restoreTreeId(false, packageName);
            final boolean hasData = dataPackages.contains(packageName);
            final boolean hasObb = obbPackages.contains(packageName);
            final boolean data = hasData && DataObbAccess.hasGrant(activity, dataTree, true);
            final boolean obb = hasObb && DataObbAccess.hasGrant(activity, obbTree, true);
            viewHolder.tv_package_name.setText(packageName);
            viewHolder.ivData.setImageResource(data ? R.drawable.shape_green_dot : R.drawable.shape_red_dot);
            viewHolder.ivObb.setImageResource(obb ? R.drawable.shape_green_dot : R.drawable.shape_red_dot);
            viewHolder.tv_data.setText("Data(" + (getContext().getResources().getString(data ? R.string.permission_granted : R.string.permission_denied)) + ")");
            viewHolder.tv_obb.setText("Obb(" + (getContext().getResources().getString(obb ? R.string.permission_granted : R.string.permission_denied)) + ")");
            viewHolder.tv_data.setVisibility(hasData ? View.VISIBLE : View.GONE);
            viewHolder.tv_obb.setVisibility(hasObb ? View.VISIBLE : View.GONE);
            viewHolder.ivData.setVisibility(hasData ? View.VISIBLE : View.GONE);
            viewHolder.ivObb.setVisibility(hasObb ? View.VISIBLE : View.GONE);
            viewHolder.tv_data_grant.setVisibility(hasData ? View.VISIBLE : View.GONE);
            viewHolder.tv_obb_grant.setVisibility(hasObb ? View.VISIBLE : View.GONE);
            viewHolder.tv_data_grant.setText(data ? R.string.data_obb_regrant : R.string.permission_grant);
            viewHolder.tv_obb_grant.setText(obb ? R.string.data_obb_regrant : R.string.permission_grant);
            viewHolder.tv_copy.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    EnvironmentUtil.clip2Clipboard(packageName);
                    ToastManager.showToast(activity, activity.getResources().getString(R.string.snack_bar_clipboard), Toast.LENGTH_SHORT);
                }
            });
            viewHolder.tv_data_grant.setOnClickListener(v -> request.open(dataTree));
            viewHolder.tv_obb_grant.setOnClickListener(v -> request.open(obbTree));
        }

        @Override
        public int getItemCount() {
            return packageNames.size();
        }
    }

    private static class ViewHolder extends RecyclerView.ViewHolder {
        TextView tv_package_name, tv_data, tv_obb;
        ImageView ivData, ivObb;
        TextView tv_data_grant;
        TextView tv_obb_grant;
        TextView tv_copy;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            tv_package_name = itemView.findViewById(R.id.pn);
            ivData = itemView.findViewById(R.id.pDataDot);
            ivObb = itemView.findViewById(R.id.pObbDot);
            tv_data = itemView.findViewById(R.id.pDataTv);
            tv_copy = itemView.findViewById(R.id.pCopy);
            tv_data_grant = itemView.findViewById(R.id.pDataGrant);
            tv_obb = itemView.findViewById(R.id.pObbTv);
            tv_obb_grant = itemView.findViewById(R.id.pObbGrant);
        }
    }
}
