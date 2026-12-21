package org.biologer.biologer.gui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.CheckBoxPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceScreen;

import org.biologer.biologer.App;
import org.biologer.biologer.helpers.Localisation;
import org.biologer.biologer.R;
import org.biologer.biologer.network.GetTaxaGroups;
import org.biologer.biologer.network.InternetConnection;
import org.biologer.biologer.sql.TaxonGroupsDb;
import org.biologer.biologer.sql.TaxonGroupsDb_;
import org.biologer.biologer.sql.TaxonGroupsTranslationDb;
import org.biologer.biologer.sql.TaxonGroupsTranslationDb_;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import io.objectbox.Box;
import io.objectbox.query.Query;

/**
 * Displays the list of taxa groups as checkboxes. The checked state is persisted
 * automatically by CheckBoxPreference (SharedPreferences) and used by
 * TaxonSearchHelper to filter taxa suggestions at query time.
 * No taxa data is downloaded or deleted from here.
 */
public class PreferencesTaxaGroupsFragment extends PreferenceFragmentCompat {
    private static final String TAG = "Biologer.PreferencesT";
    ArrayList<CheckBoxPreference> checkBoxes = new ArrayList<>();
    String locale = Localisation.getLocaleScript();
    PreferenceScreen preferenceScreen;

    private final BroadcastReceiver broadcastReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null) {
                if (Objects.equals(intent.getAction(), GetTaxaGroups.TASK_COMPLETED)) {
                    String message = intent.getStringExtra(GetTaxaGroups.TASK_COMPLETED_MESSAGE);
                    if (message != null) {
                        if (message.equals("done")) {
                            Log.d(TAG, "Broadcast received message of success (done).");
                            getItemsAndPopulate();
                        } else {
                            Log.e(TAG, message);
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show();
                        }
                    } else {
                        Log.e(TAG, "Broadcast received null message.");
                    }
                }
            } else {
                Log.e(TAG, "Broadcaster received null intent.");
            }
        }
    };

    @Override
    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        // This is a workaround in order to change background color of the fragment
        getListView().setBackgroundResource(R.color.fragment_background);
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        addPreferencesFromResource(R.xml.preferences_taxa_groups);
        preferenceScreen = this.getPreferenceScreen();
        Log.d(TAG, "Starting fragment for taxa groups preferences.");

        // Set the title for this preference screen
        PreferenceCategory preferenceCategory = new PreferenceCategory(preferenceScreen.getContext());
        preferenceCategory.setTitle(getString(R.string.groups_of_taxa));
        preferenceCategory.setIconSpaceReserved(false);
        preferenceScreen.addPreference(preferenceCategory);

        addSelectAllDeselectAll();

        if (InternetConnection.downloadEnabled(getContext())) {
            // Fetch taxa groups from server and then populate the Preferences
            Context context = getContext();
            if (context != null && InternetConnection.isConnected(context)) {
                final Intent getTaxaGroups = new Intent(context, GetTaxaGroups.class);
                context.startService(getTaxaGroups);
            }
        } else {
            // Just populate the preferences from the local SQL
            getItemsAndPopulate();
        }
    }

    /**
     * Adds "Select all" and "Deselect all" shortcuts above the taxa groups list.
     * Both simply toggle all group checkboxes; CheckBoxPreference persists
     * the new state to SharedPreferences automatically.
     */
    private void addSelectAllDeselectAll() {
        Context context = getContext();
        if (context == null) {
            Log.e(TAG, "No context available for populating preferences.");
            return;
        }

        Preference selectAll = new Preference(context);
        selectAll.setKey("select_all_groups");
        selectAll.setTitle(R.string.select_all_groups);
        selectAll.setIconSpaceReserved(false);
        selectAll.setOnPreferenceClickListener(preference -> {
            Log.d(TAG, "Select all groups clicked.");
            for (CheckBoxPreference checkBox : checkBoxes) {
                if (checkBox != null) {
                    checkBox.setChecked(true);
                }
            }
            return true;
        });
        preferenceScreen.addPreference(selectAll);

        Preference deselectAll = new Preference(context);
        deselectAll.setKey("deselect_all_groups");
        deselectAll.setTitle(R.string.deselect_all_groups);
        deselectAll.setIconSpaceReserved(false);
        deselectAll.setOnPreferenceClickListener(preference -> {
            Log.d(TAG, "Deselect all groups clicked.");
            for (CheckBoxPreference checkBox : checkBoxes) {
                if (checkBox != null) {
                    checkBox.setChecked(false);
                }
            }
            return true;
        });
        preferenceScreen.addPreference(deselectAll);
    }

    private void getItemsAndPopulate() {
        // Query Parent groups from SQL
        Box<TaxonGroupsDb> taxonGroupsDataBox = App.get().getBoxStore().boxFor(TaxonGroupsDb.class);
        Query<TaxonGroupsDb> query = taxonGroupsDataBox
                .query(TaxonGroupsDb_.parentId.equal(0))
                .build();
        List<TaxonGroupsDb> listParents = query.find();
        query.close();

        for (int i = 0; i < listParents.size(); i++) {
            Log.d(TAG, "Parent group: " + listParents.get(i).getName());
            Long id = listParents.get(i).getId();
            String name = listParents.get(i).getName();

            // Get the translation for Parent groups
            Box<TaxonGroupsTranslationDb> taxonGroupsTranslationDataBox = App.get().getBoxStore().boxFor(TaxonGroupsTranslationDb.class);
            Query<TaxonGroupsTranslationDb> groups_translation = taxonGroupsTranslationDataBox
                    .query(TaxonGroupsTranslationDb_.locale.equal(locale)
                            .and(TaxonGroupsTranslationDb_.viewGroupId.equal(id)))
                    .build();
            List<TaxonGroupsTranslationDb> listParentTranslation = groups_translation.find();
            groups_translation.close();

            if (!listParentTranslation.isEmpty()) {
                String localised_name = listParentTranslation.get(0).getNative_name();
                if (localised_name != null) {
                    populateGroup(preferenceScreen, localised_name, String.valueOf(id), false);
                } else {
                    populateGroup(preferenceScreen, name, String.valueOf(id), false);
                }
            } else {
                populateGroup(preferenceScreen, name, String.valueOf(id), false);
            }

            // List all children within parent
            Box<TaxonGroupsDb> taxonGroupsDataBox1 = App.get().getBoxStore().boxFor(TaxonGroupsDb.class);
            Query<TaxonGroupsDb> children = taxonGroupsDataBox1
                    .query(TaxonGroupsDb_.parentId.equal(id))
                    .build();
            List<TaxonGroupsDb> listChildren = children.find();
            children.close();

            for (int j = 0; j < listChildren.size(); j++) {
                Long child_id = listChildren.get(j).getId();
                String child_name = listChildren.get(j).getName();
                Log.d(TAG, "Child group: " + child_name + " (" + child_id + "); parent: " + name + " (" + id + ")");

                // Get the translation for Children groups
                Box<TaxonGroupsTranslationDb> taxonGroupsTranslationDataBox1 = App.get().getBoxStore().boxFor(TaxonGroupsTranslationDb.class);
                Query<TaxonGroupsTranslationDb> children_translation = taxonGroupsTranslationDataBox1
                        .query(TaxonGroupsTranslationDb_.locale.equal(locale)
                                .and(TaxonGroupsTranslationDb_.viewGroupId.equal(child_id)))
                        .build();
                List<TaxonGroupsTranslationDb> listChildTranslation = children_translation.find();
                children_translation.close();

                if (!listChildTranslation.isEmpty()) {
                    String localised_child_name = listChildTranslation.get(0).getNative_name();
                    if (localised_child_name != null) {
                        populateGroup(preferenceScreen, localised_child_name, String.valueOf(child_id), true);
                    } else {
                        populateGroup(preferenceScreen, name, String.valueOf(child_id), true);
                    }
                } else {
                    populateGroup(preferenceScreen, name, String.valueOf(child_id), true);
                }
            }
        }
    }

    // Add individual checkbox to the list
    private void populateGroup(PreferenceScreen preferenceScreen, String name, String key, Boolean reserve_icon_space) {
        Context context = getContext();
        if (context == null) {
            Log.e(TAG, "No context available for populating preferences.");
            return;
        }
        CheckBoxPreference checkBoxPreference = new CheckBoxPreference(context);
        checkBoxes.add(checkBoxPreference);
        int last = checkBoxes.size() - 1;
        checkBoxes.get(last).setKey(key);
        checkBoxes.get(last).setTitle(name);
        checkBoxes.get(last).setChecked(true);
        checkBoxes.get(last).setIconSpaceReserved(reserve_icon_space);

        preferenceScreen.addPreference(checkBoxes.get(last));

        checkBoxes.get(last).setOnPreferenceChangeListener((preference, newValue) -> {
            int id = Integer.parseInt(preference.getKey());
            Log.d(TAG, "Item " + preference.getTitle() + " (" + id + ") clicked.");
            boolean newCheckedState = Boolean.TRUE.equals(newValue);

            // Query to determine if this is a parent or child checkbox
            Box<TaxonGroupsDb> taxonGroupsDataBox = App.get().getBoxStore().boxFor(TaxonGroupsDb.class);
            try (Query<TaxonGroupsDb> query = taxonGroupsDataBox
                    .query(TaxonGroupsDb_.id.equal(id))
                    .build()) {
                List<TaxonGroupsDb> listSelected = query.find();
                if (!listSelected.isEmpty() && listSelected.get(0).getParentId() == 0) {
                    Log.d(TAG, "This checkbox preference is a parent. Cascading state to children.");

                    // Cascade the new state to all children of this parent group
                    try (Query<TaxonGroupsDb> query1 = taxonGroupsDataBox
                            .query(TaxonGroupsDb_.parentId.equal(id))
                            .build()) {
                        List<TaxonGroupsDb> listChildren = query1.find();
                        for (int i = 0; i < listChildren.size(); i++) {
                            String childKey = String.valueOf(listChildren.get(i).getId());
                            CheckBoxPreference childPreference = findPreference(childKey);
                            if (childPreference != null) {
                                childPreference.setChecked(newCheckedState);
                            }
                        }
                    }
                } else {
                    Log.d(TAG, "This checkbox preference is a child.");
                }
            }

            return true;
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() != null) {
            IntentFilter filter = new IntentFilter();
            filter.addAction(GetTaxaGroups.TASK_COMPLETED);
            LocalBroadcastManager.getInstance(getActivity()).registerReceiver(broadcastReceiver, filter);
        }
        Log.d(TAG, "Resuming TaxaGroupsPreferences Fragment.");
    }

    @Override
    public void onPause() {
        super.onPause();
        if (getActivity() != null) {
            LocalBroadcastManager.getInstance(getActivity()).unregisterReceiver(broadcastReceiver);
        }
        Log.d(TAG, "Pausing TaxaGroupsPreferences Fragment.");
    }

}