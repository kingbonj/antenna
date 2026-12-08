package net.programmierecke.radiodroid2;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public class FragmentAbout extends Fragment {
    public FragmentAbout() {
        super(R.layout.layout_about);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        String version = BuildConfig.VERSION_NAME;
        String gitHash = getString(R.string.GIT_HASH);
        if (!gitHash.isEmpty()) {
            version += " (git " + gitHash + ")";
        }
        TextView versionView = view.findViewById(R.id.about_version);
        versionView.setText(getString(R.string.about_version, version + " · " + getString(R.string.BUILD_DATE)));
        view.findViewById(R.id.about_license).setOnClickListener(button -> showLicense());
    }

    @Override
    public void onResume() {
        super.onResume();
        ((ActivityMain) requireActivity()).getToolbar().setTitle(R.string.settings_about);
    }

    private void showLicense() {
        String license;
        try (InputStream input = getResources().openRawResource(R.raw.gpl_3)) {
            ByteArrayOutputStream content = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) {
                content.write(buffer, 0, count);
            }
            license = new String(content.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            license = getString(R.string.about_license_error);
        }

        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.about_license_title)
                .setMessage(license)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }
}
