package org.biologer.biologer.gui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import org.biologer.biologer.BuildConfig;
import org.biologer.biologer.R;
import org.biologer.biologer.SettingsManager;
import org.biologer.biologer.databinding.FragmentAboutBinding;

public class FragmentAbout extends Fragment {

    private FragmentAboutBinding binding;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = FragmentAboutBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onStart() {
        super.onStart();
        View view = getView();

        // Get the name of the database currently in use
        if (view != null) {
            binding.textViewDatabase.setText(SettingsManager.getDatabaseName());
        }

        // Add onClick to the biologer.org link
        binding.textViewUrl.setOnClickListener(view1 -> {
            Intent browserIntent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://biologer.org"));
            startActivity(browserIntent);
        });

        // Add onClick to the info.biologer.org link. The URL is taken from a
        // locale-specific string resource, so each language opens its own
        // version of the page (e.g. /sr, /sr_latin, /hr, /bs), falling back
        // to the default English page for the remaining locales.
        binding.textViewInfoUrl.setOnClickListener(view1 -> {
            Intent browserIntent = new Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(getString(R.string.info_biologer_org_url))
            );
            startActivity(browserIntent);
        });

        String version = " " + BuildConfig.VERSION_NAME;
        binding.textView8.setText(version);

    }
}
