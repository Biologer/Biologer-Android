package org.biologer.biologer.gui;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.StringRes;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.location.LocationListenerCompat;
import androidx.exifinterface.media.ExifInterface;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.preference.PreferenceManager;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import com.bumptech.glide.Glide;
import com.google.android.gms.maps.model.LatLng;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipDrawable;
import com.google.android.material.textfield.TextInputEditText;

import org.biologer.biologer.helpers.ElevationHelper;
import org.biologer.biologer.helpers.Localisation;
import org.biologer.biologer.R;
import org.biologer.biologer.SettingsManager;
import org.biologer.biologer.sql.PhotoDb;
import org.biologer.biologer.viewmodels.ObservationViewModel;
import org.biologer.biologer.adapters.TaxaListAdapter;
import org.biologer.biologer.databinding.ActivityObservationBinding;
import org.biologer.biologer.helpers.DateHelper;
import org.biologer.biologer.helpers.FileManipulation;
import org.biologer.biologer.helpers.ObjectBoxHelper;
import org.biologer.biologer.helpers.PhotoUtils;
import org.biologer.biologer.workers.PreparePhotosWorker;
import org.biologer.biologer.helpers.TaxonSearchHelper;
import org.biologer.biologer.sql.EntryDb;
import org.biologer.biologer.sql.ObservationTypesDb;
import org.biologer.biologer.sql.StageDb;
import org.biologer.biologer.sql.TaxonDb;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class ActivityObservation extends AppCompatActivity implements View.OnClickListener,
        SwipeRefreshLayout.OnRefreshListener {

    private static final String TAG = "Biologer.Entry";
    private static final int REQUEST_MEDIA_LOCATION_PERMISSION = 1001;
    /** A picked photo whose location differs from the entry by more than this is offered to the user (issue #27). */
    private static final float PHOTO_LOCATION_THRESHOLD_METERS = 50f;
    /** A picked photo whose capture time differs from the entry date by more than this is offered to the user (issue #30). */
    private static final long PHOTO_DATE_THRESHOLD_MILLIS = 10 * 60 * 1000L;
    private static final String PREF_ALWAYS_USE_PHOTO_LOCATION = "always_use_photo_location";
    private static final String PREF_ALWAYS_USE_PHOTO_DATE = "always_use_photo_date";
    private LocationManager locationManager;
    private LocationListenerCompat locationListener;
    private TaxonSearchHelper taxonSearchHelper;
    private ObservationViewModel viewModel;
    private ActivityObservationBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityObservationBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setupToolbar();
        setupLocationListenerAndManager();

        if (isNewEntry()) {
            Log.i(TAG, "Starting new entry.");
            addNewViewModel();
            if (!viewModel.isLocationFromPhoto()) {
                // Start obtaining location, unless the entry already uses the
                // location stored in a photo - a GPS fix would overwrite it.
                getLocation(100, 2);
            }
            addObservedTag(); // Add Observed Type by default
        } else {
            Log.d(TAG, "Opening existing entry.");
            loadExistingViewModel();
            fillExistingEntry(); // Update the UI from View Model
            if (viewModel.getTimeCountId() != null) {
                setupEntryAsTimedCount(); // Just hide unnecessary stuff from UI.
            }
        }

        setupView(); // Get on click listeners and watchers
        setViewModelObservers(); // Start getting the data from the ViewModel and update UI
        fillObservationTypes(); // Populate Chip programmatically from the database
        setupOnBackPressed();
    }

    private void setupEntryAsTimedCount() {
        binding.textInputLayoutSpecimensNo.setVisibility(View.GONE);
        binding.linearLayoutDateAndTime.setVisibility(View.GONE);
        binding.materialCheckBoxDead.setVisibility(View.GONE);
        binding.textInputLayoutStages.setVisibility(View.GONE);
        binding.linearLayoutLocation.setVisibility(View.GONE);
    }

    private void addObservedTag() {
        Long id = ObjectBoxHelper.getIdForObservedTag();
        if (id != null) {
            int id_for_observed_tag = id.intValue();
            viewModel.addObservationType(id_for_observed_tag);
        }
    }

    private void setupView() {
        binding.swipeRefreshLayout.setOnRefreshListener(this);
        binding.textInputEditTextStages.setOnClickListener(this);
        binding.checkBoxMale.setOnClickListener(this);
        binding.checkBoxFemale.setOnClickListener(this);
        binding.textInputEditTextAtlasCode.setOnClickListener(this);
        binding.materialCheckBoxDead.setOnClickListener(this);
        // Buttons to add and delete images
        binding.imageViewPicture1.setOnClickListener(this);
        binding.imageViewDeletePicture1.setOnClickListener(this);
        binding.imageViewPicture2.setOnClickListener(this);
        binding.imageViewDeletePicture2.setOnClickListener(this);
        binding.imageViewPicture3.setOnClickListener(this);
        binding.imageViewDeletePicture3.setOnClickListener(this);
        binding.imageViewPhotoFromCamera.setOnClickListener(this);
        binding.imageViewPhotoFromGallery.setOnClickListener(this);
        // Map icon
        binding.imageViewMap.setOnClickListener(this);
        binding.linearLayoutLocation.setOnClickListener(this);
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(this);
        // Show advanced options for data entry if selected in preferences.
        // But ignore this option for Time Counts Entry.
        if (viewModel.getTimeCountId() == null) {
            if (!preferences.getBoolean("advanced_interface", false)) {
                binding.linearLayoutDateAndTime.setVisibility(View.GONE);
            } else {
                binding.linearLayoutDateAndTime.setVisibility(View.VISIBLE);
            }
        }
        // Fill in the drop-down menu with list of taxa
        TaxaListAdapter adapter = new TaxaListAdapter(this, R.layout.taxa_dropdown_list, new ArrayList<>());
        binding.autoCompleteTextViewSpeciesName.setAdapter(adapter);
        binding.autoCompleteTextViewSpeciesName.setThreshold(2);
        taxonSearchHelper = new TaxonSearchHelper(this);
        binding.autoCompleteTextViewSpeciesName.setOnItemClickListener(
                (parent, view, position, id) -> {
            TaxonDb taxonDb = (TaxonDb) parent.getItemAtPosition(position);
            binding.autoCompleteTextViewSpeciesName.setText(taxonDb.getLatinName());
            viewModel.setTaxonId(taxonDb.getId());
            viewModel.setTaxonSuggestion(taxonDb.getLatinName());
            viewModel.setTaxonSelectedFromTheList(true);
            showStagesAndAtlasCode(preferences);
        });
        binding.autoCompleteTextViewSpeciesName.addTextChangedListener(new TextWatcher() {
            final Handler handler = new Handler(Looper.getMainLooper());
            Runnable runnable;
            String entered_name = null;

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                entered_name = String.valueOf(s);
            }

            @Override
            public void afterTextChanged(Editable s) {
                final String changed_entered_name = String.valueOf(s);
                if (changed_entered_name.equals(entered_name)) {
                    Log.d(TAG, "TextChanged call ignored, previous text and entered text is the same.");
                } else {
                    // Try to get the Latin name from ObjectBox database
                    handler.removeCallbacks(runnable);
                    runnable = () -> {

                        // Remove atlas code and stage for taxa not selected from the list
                        if (!viewModel.isTaxonSelectedFromTheList()) {
                            hideStagesAndAtlasCode();
                            viewModel.setTaxonId(null);
                        }
                        viewModel.setTaxonSelectedFromTheList(false);

                        // TODO The list could contain only species names and IDs to be mode memory efficient
                        List<TaxonDb> allTaxaLists = taxonSearchHelper.searchTaxa(s.toString(), 0);

                        // Add the Query to the drop-down list (adapter)
                        TaxaListAdapter adapter1 =
                                new TaxaListAdapter(ActivityObservation.this, R.layout.taxa_dropdown_list, allTaxaLists);
                        binding.autoCompleteTextViewSpeciesName.setAdapter(adapter1);
                        adapter1.notifyDataSetChanged();

                        // Enable/disable Save button in the Toolbar
                        if (binding.autoCompleteTextViewSpeciesName.getText().toString().length() > 1) {
                            viewModel.setSaveEnabled(true);
                            Log.d(TAG, "Taxon is set to: " + binding.autoCompleteTextViewSpeciesName.getText());
                            viewModel.setTaxonSuggestion(binding.autoCompleteTextViewSpeciesName.getText().toString());
                        } else {
                            viewModel.setSaveEnabled(false);
                            Log.d(TAG, "Taxon entry field is empty.");
                        }
                        invalidateOptionsMenu();
                    };
                    handler.postDelayed(runnable, 300);
                }
            }
        });

        binding.editTextDate.setOnClickListener(v -> {
            Calendar calendar = viewModel.getCalendar().getValue();
            if (calendar != null) {
                DialogFragment dateFragment = new FragmentDatePicker();
                dateFragment.show(getSupportFragmentManager(), "datePicker");
            }
        });

        binding.editTextTime.setOnClickListener(v -> {
            Calendar calendar = viewModel.getCalendar().getValue();
            if (calendar != null) {
                DialogFragment timeFragment = new FragmentTimePicker();
                timeFragment.show(getSupportFragmentManager(), "timePicker");
            }
        });

        // Activate the field for species name and show the keyboard.
        binding.autoCompleteTextViewSpeciesName.requestFocus();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);

        binding.textInputEditTextSpecimensNo.addTextChangedListener(new TextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                if (s != null) {
                    if (!s.toString().isEmpty()) {
                        viewModel.setNumberOfSpecimens(Integer.parseInt(s.toString()));
                    } else {
                        viewModel.setNumberOfSpecimens(null);
                    }
                }
            }

            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {

            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {

            }
        });

        binding.textInputEditTextAtlasCode.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence charSequence, int i, int i1, int i2) {
            }

            @Override
            public void onTextChanged(CharSequence charSequence, int i, int i1, int i2) {
                Long atlas_code_id = getAtlasCode();
                viewModel.setAtlasCode(atlas_code_id);
                if (viewModel.getCallTagIndex() != null) {
                    Chip chip = (Chip) binding.chipGroupObservationTypes.getChildAt(viewModel.getCallTagIndex());
                    if (atlas_code_id != null && atlas_code_id == 2) {
                        Log.d(TAG, "This atlas code assume that the bird was calling...");
                        chip.setChecked(true);
                        viewModel.setCallTagSelected(true);
                    } else {
                        if (viewModel.isCallTagSelected()) {
                            chip.setChecked(false);
                            viewModel.setCallTagSelected(false);
                        }
                    }
                }
            }

            @Override
            public void afterTextChanged(Editable editable) {
            }
        });
    }

    private void setupLocationListenerAndManager() {
        // Define locationListener and locationManager in order
        // to receive the Location.
        locationListener = new LocationListenerCompat() {
            @Override
            public void onLocationChanged(@NonNull Location location) {
                if (viewModel.isLocationFromPhoto()) {
                    // The user chose the coordinates stored in a photo; a GPS fix
                    // must not overwrite them (issue #3).
                    Log.d(TAG, "GPS fix ignored: the entry uses the photo location.");
                    return;
                }
                viewModel.setCoordinates(new LatLng(location.getLatitude(), location.getLongitude()));
                if (location.hasAltitude() && location.getAltitude() > 0) {
                    viewModel.setElevation(location.getAltitude());
                } else {
                    viewModel.setElevation(null);
                    updateElevationFromApi(location.getLatitude(), location.getLongitude());
                }
                viewModel.setAccuracy((double) location.getAccuracy());
            }

            @Override
            public void onProviderEnabled(@NonNull String s) {
                Log.i(TAG, "Location provider is enabled.");
            }

            @Override
            public void onProviderDisabled(@NonNull String s) {
                Log.i(TAG, "Location provider is disabled.");
                if (!isFinishing()) {
                    AlertDialog.Builder builder = new AlertDialog.Builder(ActivityObservation.this);
                    builder.setMessage(getString(R.string.global_location_disabled))
                            .setCancelable(true)
                            .setPositiveButton(R.string.yes, (dialog, id) -> startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
                            .setNegativeButton(getString(R.string.no), (dialog, id) -> dialog.dismiss());
                    AlertDialog alert = builder.create();
                    alert.show();
                }
            }
        };

        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
    }

    private void updateElevationFromApi(double latitude, double longitude) {
        ElevationHelper.fetchElevation(this, latitude, longitude, new ElevationHelper.ElevationCallback() {
            @Override
            public void onSuccess(Long elev) {
                if (elev != null && elev > 0 && !isFinishing()) {
                    viewModel.setElevation((double) elev);
                    Log.d(TAG, "Elevation updated from API: " + elev);
                }
            }

            @Override
            public void onFailure(Throwable t) {
                Log.w(TAG, "Failed to fetch elevation from API: " + t.getMessage());
            }
        });
    }

    private void setViewModelObservers() {
        viewModel.getPhotos().observe(this, photoList -> {
            int photoCount = (photoList != null) ? photoList.size() : 0;
            Log.d(TAG, "Photos updated. Count: " + photoCount);

            // Part 1: Check if add photo buttons (camera/gallery) should be disabled
            disablePhotoButtons(photoCount >= 3);

            // Part 2: Show images if there are some
            binding.frameLayoutPicture1.setVisibility(View.GONE);
            binding.frameLayoutPicture2.setVisibility(View.GONE);
            binding.frameLayoutPicture3.setVisibility(View.GONE);

            if (photoList != null) {
                for (int i = 0; i < photoList.size(); i++) {
                    PhotoDb photo = photoList.get(i);
                    String path = photo.getLocalPath();

                    if (i == 0) {
                        binding.frameLayoutPicture1.setVisibility(View.VISIBLE);
                        loadImageThumbnail(path, binding.imageViewPicture1, binding.frameLayoutPicture1);
                    } else if (i == 1) {
                        binding.frameLayoutPicture2.setVisibility(View.VISIBLE);
                        loadImageThumbnail(path, binding.imageViewPicture2, binding.frameLayoutPicture2);
                    } else if (i == 2) {
                        binding.frameLayoutPicture3.setVisibility(View.VISIBLE);
                        loadImageThumbnail(path, binding.imageViewPicture3, binding.frameLayoutPicture3);
                    }
                }
            }

            // Part 3: Update Observation Types to include "Photographed" tag if there are images
            Long id_photo_tag = ObjectBoxHelper.getIdForPhotographedTag();
            if (id_photo_tag != null) {
                int tagId = id_photo_tag.intValue();

                if (photoCount > 0) {
                    if (!viewModel.getObservationTypes().contains(tagId)) {
                        viewModel.addObservationType(tagId);
                        Log.d(TAG, "Added 'Photographed' tag to ViewModel.");
                    }
                } else {
                    if (viewModel.getObservationTypes().contains(tagId)) {
                        viewModel.removeObservationType(tagId);
                        Log.d(TAG, "Removed 'Photographed' tag from ViewModel.");
                    }
                }
            }

        });

        viewModel.getCalendar().observe(this, calendar -> {
            Log.d(TAG, "Calendar changed.");
            binding.editTextDate.setText(DateHelper.getLocalizedCalendarDate(calendar));
            binding.editTextTime.setText(DateHelper.getLocalizedCalendarTime(calendar));
        });

        viewModel.getCoordinates().observe(this, coordinates -> {
            Log.d(TAG, "Coordinates changed.");
            binding.textViewLatitude.setText(viewModel.getLocalizedLatitiudeString());
            binding.textViewLongitude.setText(viewModel.getLocalizedLongitudeString());
            binding.linearLayoutUnknownCoordinates.setVisibility(View.GONE);
            binding.linearLayoutCoordinates.setVisibility(View.VISIBLE);
        });

        viewModel.getAccuracy().observe(this, accuracy -> {
            // Update the coordinate accuracy labels
            if (accuracy == null || accuracy == 0.0) {
                binding.textViewAccuracy.setText(R.string.unknown);
                binding.textViewAccuracyMeters.setVisibility(View.GONE);
            } else {
                binding.textViewAccuracy.setText(String.valueOf(viewModel.getRoundedAccuracy().intValue()));
                binding.textViewAccuracyMeters.setVisibility(View.VISIBLE);
                // Set the colors to red if the accuracy is low
                if (accuracy <= 25) {
                    binding.textViewAccuracyMeters.setTextColor(
                            ContextCompat.getColor(this,R.color.checkBox_text));
                    binding.textViewAccuracy.setTextColor(
                            ContextCompat.getColor(this, R.color.checkBox_text));
                } else {
                    binding.textViewAccuracyMeters.setTextColor(
                            ContextCompat.getColor(this, R.color.warningRed));
                    binding.textViewAccuracy.setTextColor(
                            ContextCompat.getColor(this, R.color.warningRed));
                }
            }
        });

        viewModel.getCalendar().observe(this, calendar -> {
            binding.editTextDate.setText(DateHelper.getLocalizedCalendarDate(calendar));
            binding.editTextTime.setText(DateHelper.getLocalizedCalendarTime(calendar));
        });

        viewModel.getDead().observe(this, dead -> {
            Log.d(TAG, "Specimen is dead? " + dead);
            if (dead) {
                binding.materialCheckBoxDead.setChecked(true);
                binding.textInputLayoutDeathComment.setVisibility(View.VISIBLE);
            } else {
                binding.materialCheckBoxDead.setChecked(false);
                binding.textInputLayoutDeathComment.setVisibility(View.GONE);
                binding.textInputEditTextDeathComment.setText("");
            }
        });

        viewModel.getSex().observe(this, sex -> {
            Log.i(TAG, "Sex view model set to " + sex);
            if (sex != null) {
                if (sex.equals("male")) {
                    Log.i(TAG, "Setting as males");
                    binding.checkBoxMale.setChecked(true);
                    binding.checkBoxFemale.setChecked(false);
                    binding.textInputLayoutSpecimensNo.setHint(getString(R.string.number_of_males));
                    return;
                }
                if (sex.equals("female")) {
                    binding.checkBoxMale.setChecked(false);
                    binding.checkBoxFemale.setChecked(true);
                    binding.textInputLayoutSpecimensNo.setHint(getString(R.string.number_of_females));
                } else {
                    binding.checkBoxMale.setChecked(false);
                    binding.checkBoxFemale.setChecked(false);
                    binding.textInputLayoutSpecimensNo.setHint(getString(R.string.specimens_number_hint));
                }
            } else {
                binding.checkBoxMale.setChecked(false);
                binding.checkBoxFemale.setChecked(false);
                binding.textInputLayoutSpecimensNo.setHint(getString(R.string.specimens_number_hint));
            }
        });

    }

    private void loadImageThumbnail(String image, ImageView imageView, FrameLayout frame) {
        if (image != null) {
            Glide.with(this)
                    .load(image)
                    .override(100, 100)
                    .into(imageView);
            frame.setVisibility(View.VISIBLE);
        }
    }

    private void loadExistingViewModel() {
        viewModel = new ViewModelProvider(this).get(ObservationViewModel.class);
        // Get observation entry ID from the Bundle
        EntryDb observation = ObjectBoxHelper.getObservationById(
                getIntent().getLongExtra("ENTRY_ID", 0));
        if (observation != null) {
            viewModel.getFromObjectBox(observation);
            Log.d(TAG,
                    "TC ID: " + observation.getTimeCountId() + "; " +
                            "TC oldID: " + observation.getTimedCoundId() + "; " +
                            "ID: " + observation.getId() + "; " +
                            "Server ID: " + observation.getServerId());
        }
    }

    private void addNewViewModel() {
        viewModel = new ViewModelProvider(this).get(ObservationViewModel.class);
        if (viewModel.getCoordinates().getValue() != null) {
            // The activity is being recreated (e.g. after a rotation): the
            // ViewModel survives configuration changes and already holds the
            // data entered so far - including a location taken from a photo.
            // Re-initialising here would reset the coordinates to (0, 0) and
            // lose that data, so keep what is there.
            Log.d(TAG, "View model already initialised; keeping existing data.");
            return;
        }
        viewModel.setCoordinates(new LatLng(0, 0));
        Calendar calendar = Calendar.getInstance();
        viewModel.setCalendar(calendar);
        viewModel.setProject(PreferenceManager.getDefaultSharedPreferences(this)
                .getString("project_name", "0"));
        viewModel.setDataLicence(String.valueOf(ObjectBoxHelper.getDataLicense()));
        viewModel.setImageLicence(ObjectBoxHelper.getImageLicense());
    }

    private void setupToolbar() {
        // Add a toolbar to the Activity
        setSupportActionBar(binding.toolbar.toolbar);
        ActionBar actionbar = getSupportActionBar();
        if (actionbar != null) {
            actionbar.setTitle(R.string.entry_title);
            actionbar.setDisplayHomeAsUpEnabled(true);
            actionbar.setDisplayShowHomeEnabled(true);
        }
    }

    private void showStagesAndAtlasCode(SharedPreferences preferences) {
        // Check if the taxon has stages. If not hide the stages' dialog.
        if (viewModel.getTaxonId() == null) {
            Log.e(TAG, "There is no taxon ID. Skipping stages and atlas code.");
            return;
        }
        TaxonDb taxon = ObjectBoxHelper.getTaxonById(viewModel.getTaxonId());
        if (taxon == null) {
            Log.e(TAG, "There is no taxon for ID: "+ viewModel.getTaxonId()
                    + ". Skipping stages and atlas code.");
            return;
        }

        String stages = taxon.getStages();
        Log.i(TAG, "This are the stages for " + taxon.getLatinName() + ": " + stages);
        if (stages != null) {
            if (!stages.isEmpty()) {
                Log.d(TAG, "Enabling Stages for this taxon.");
                binding.textInputLayoutStages.setVisibility(View.VISIBLE);

                String[] all_stages = stages.split(";");

                // If the user changed the taxon in the meantime, we'll try to get the previous stage
                if (viewModel.getStage().getValue() != null) {
                    Log.d(TAG, "There is a stage already selected. ID: " + viewModel.getStage().getValue() + "; ");
                    StageDb stage = ObjectBoxHelper.getStageById(viewModel.getStage().getValue());
                    if (stage != null) {
                        if (Arrays.asList(all_stages).contains(String.valueOf(viewModel.getStage().getValue()))) {
                            String stageName = Localisation.getStageLocaleFromID(this, viewModel.getStage().getValue());
                            binding.textInputEditTextStages.setText(stageName);
                            binding.textInputEditTextStages.setTag(viewModel.getStage().getValue());
                        }
                    }
                }

                // If user preferences are selected, the stage for taxa will be set to adult by default.
                // Step 1: Get the preferences
                if (preferences.getBoolean("adult_by_default", false)) {
                    Log.d(TAG, "Should set adult by default.");
                    // If stage is already selected ignore this...
                    if (binding.textInputEditTextStages.getText() != null
                            && binding.textInputEditTextStages.getText().toString().isEmpty()) {
                        Log.d(TAG, "Should fill in the textViewStage.");
                        Long adultId = ObjectBoxHelper.getAdultStageIdForTaxon(taxon);
                        String stageName = Localisation.getStageLocaleFromID(this, adultId);
                        binding.textInputEditTextStages.setTag(adultId);
                        binding.textInputEditTextStages.setText(stageName);
                    }
                }
            }
        }
        if (taxon.isUseAtlasCode()) {
            Log.d(TAG, "Enabling Atlas code for this taxon.");
            binding.textInputLayoutAtlasCode.setVisibility(View.VISIBLE);
        }
    }

    private void hideStagesAndAtlasCode() {
        binding.textInputLayoutStages.setVisibility(View.GONE);
        binding.textInputEditTextStages.setTag(null);
        binding.textInputEditTextStages.setText(null);
        binding.textInputLayoutAtlasCode.setVisibility(View.GONE);
        binding.textInputEditTextAtlasCode.setText("");
        Log.d(TAG, "Taxon is not selected from the list. Disabling Stages and Atlas Codes for this taxon.");
    }

    private Boolean isNewEntry() {
        return getIntent().getBooleanExtra("IS_NEW_ENTRY", true);
    }

    private void fillExistingEntry() {
        viewModel.setModified(true);
        viewModel.setSaveEnabled(true);

        // Get the name of the taxon if there is one (when opening existing entry)
        if (viewModel.getTaxonSuggestion() != null) {
            binding.autoCompleteTextViewSpeciesName.setText(viewModel.getTaxonSuggestion());
            binding.autoCompleteTextViewSpeciesName.dismissDropDown();
        }

        // Display Atlas Code section
        if (viewModel.getTaxonId() != null) {
            viewModel.setTaxonSelectedFromTheList(true);
            if (ObjectBoxHelper.hasAtlasCode(viewModel.getTaxonId())) {
                // Set visibility if taxon has atlas code
                binding.textInputLayoutAtlasCode.setVisibility(View.VISIBLE);
                // Display the atlas code in the UI
                if (viewModel.getAtlasCode().getValue() != null) {
                    Log.d(TAG, "Setting the spinner to atlas code: " + viewModel.getAtlasCode().getValue());
                    binding.textInputEditTextAtlasCode.setText(
                            setAtlasCode(viewModel.getAtlasCode().getValue().intValue()));
                }
            }
        }

        // Get the name of the stage for the entry from the database
        if (viewModel.getStage().getValue() != null) {
            Log.d(TAG, "There is a stage already selected for this entry!");
            long stageId = (viewModel.getStage().getValue() != null)
                    ? viewModel.getStage().getValue() : 0L;
            String stageName = Localisation.getStageLocaleFromID(this, stageId);
            binding.textInputEditTextStages.setTag(stageId);
            binding.textInputEditTextStages.setText(stageName);
            binding.textInputLayoutStages.setVisibility(View.VISIBLE);
        } else {
            if (isStageAvailable(viewModel.getTaxonId())) {
                binding.textInputLayoutStages.setVisibility(View.VISIBLE);
            } else {
                binding.textInputLayoutStages.setVisibility(View.GONE);
            }
        }

        // Get the selected sex. If not selected set spinner to default...
        Log.d(TAG, "Sex of individual from previous entry is " + viewModel.getSex().getValue());
        if (viewModel.getSex().getValue() != null
                && viewModel.getSex().getValue().equals("male")) {
            Log.d(TAG, "Setting spinner selected item to male.");
            binding.checkBoxMale.setChecked(true);
        }
        if (viewModel.getSex().getValue() != null
                && viewModel.getSex().getValue().equals("female")) {
            Log.d(TAG, "Setting spinner selected item to female.");
            binding.checkBoxFemale.setChecked(true);
        }

        // Load other data
        if (viewModel.getComment() != null && !viewModel.getComment().isEmpty()) {
            binding.textInputEditTextComment.setText(viewModel.getComment());
        }
        if (viewModel.getHabitat() != null) {
            binding.textInputEditTextHabitat.setText(viewModel.getHabitat());
        }
        if (viewModel.getFoundOn() != null) {
            binding.editTextFoundOn.setText(viewModel.getFoundOn());
        }
        if (viewModel.getCauseOfDeath() != null && !viewModel.getCauseOfDeath().isEmpty()) {
            binding.textInputEditTextDeathComment.setText(viewModel.getCauseOfDeath());
        }
        if (viewModel.getNumberOfSpecimens() != null) {
            binding.textInputEditTextSpecimensNo.setText(String.valueOf(viewModel.getNumberOfSpecimens()));
        }

    }

    // Add Save button in the right part of the toolbar
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.entry_activity_menu, menu);
        return true;
    }

    // Customize Save item to enable if when needed
    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem item = menu.findItem(R.id.action_save_entry);
        if (viewModel.isSaveEnabled()) {
            item.setEnabled(true);
            Objects.requireNonNull(item.getIcon()).setAlpha(255);
        } else {
            // disabled
            item.setEnabled(false);
            Objects.requireNonNull(item.getIcon()).setAlpha(30);
        }
        return true;
    }

    // Process running after clicking the toolbar buttons
    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
        }
        if (id == R.id.action_save_entry) {
            saveEntry1();
        }
        return true;
    }

    private void setupOnBackPressed() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                Log.i(TAG, "Back button is pressed!");
                deleteUnsavedImages();
                finish();
            }
        });
    }

    // On click
    @SuppressLint("NonConstantResourceId")
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.textInputEditTextAtlasCode) {
            getAtlasCodeForList();
        } else if (id == R.id.textInputEditTextStages) {
            getStageForTaxon();
        } else if (id == R.id.checkBoxMale) {
            Log.d(TAG, "Males checkbox selected!");
            updateSexViewModel("male");
        } else if (id == R.id.checkBoxFemale) {
            Log.d(TAG, "Females checkbox selected!");
            updateSexViewModel("female");
        } else if (id == R.id.imageViewDeletePicture1) {
            deletePhotoAt(0);
        } else if (id == R.id.imageViewPicture1) {
            openPhotoAt(0);
        } else if (id == R.id.imageViewDeletePicture2) {
            deletePhotoAt(1);
        } else if (id == R.id.imageViewPicture2) {
            openPhotoAt(1);
        } else if (id == R.id.imageViewDeletePicture3) {
            deletePhotoAt(2);
        } else if (id == R.id.imageViewPicture3) {
            openPhotoAt(2);
        } else if (id == R.id.materialCheckBoxDead) {
            viewModel.checkDead();
        } else if (id == R.id.linearLayoutLocation || id == R.id.imageViewMap) {
            showMap();
        } else if (id == R.id.imageViewPhotoFromCamera) {
            takePhoto();
        } else if (id == R.id.imageViewPhotoFromGallery) {
            openGalleryPicker();
        }
    }

    private void updateSexViewModel(String sex) {
        if (viewModel.getSex().getValue() == null) {
            viewModel.setSex(sex);
        } else {
            if (viewModel.getSex().getValue().equals(sex)) {
                viewModel.setSex("");
            } else {
                viewModel.setSex(sex);
            }
        }
    }

    private void viewImage(String image) {
        Intent intent = new Intent(this, ActivityViewImage.class);
        intent.putExtra("image", image);
        startActivity(intent);
    }

    private void deleteImageFile(String image) {
        if (image != null) {
            String filename = new File(image).getName();
            final File file = new File(getFilesDir(), filename);
            boolean b = file.delete();
            Log.d(TAG, "Deleting image " + filename + " returned: " + b);
        }
    }

    /*
    /  PART 1: Check if taxon exist in GreenDao database
    */
    private void saveEntry1() {
        // Ensure that the taxon is entered correctly
        if (viewModel.getTaxonId() == null) {
            Log.d(TAG, "The taxon does not exist in GreenDao database. Asking user to save it as is.");
            buildAlertMessageInvalidTaxon();
        } else {
            TaxonDb taxon = ObjectBoxHelper.getTaxonById(viewModel.getTaxonId());
            if (taxon == null) {
                Log.e(TAG, "Taxon is null, could not save it!");
                return;
            }
            Log.d(TAG, "The taxon with ID " + viewModel.getTaxonId()
                    + " selected. Checking coordinates and saving the entry!");
            viewModel.setTaxonId(taxon.getId());
            saveEntry2();
        }
    }

    /*
    /  PART 2: Check if the coordinates are OK
    */
    private void saveEntry2() {
        // If the location is not loaded, warn the user and
        // don’t send crappy data into the online database!
        LatLng latLng = viewModel.getCoordinates().getValue();
        if (latLng != null) {
            if (latLng.latitude == 0) {
                buildAlertMessageNoCoordinates();
            } else {
                // If the location is not precise ask the user to
                // wait. But, not if the location is taken from the map
                // or if the user opened existing entry.
                if (viewModel.getAccuracy().getValue() == null ||
                        viewModel.getAccuracy().getValue() <= 25 ||
                        viewModel.isLocationFromTheMap() ||
                        !isNewEntry()) {
                    saveEntry3();
                } else {
                    buildAlertMessageImpreciseCoordinates();
                }
            }
        }
    }

    /*
    /  PART 3: Check if the location has been changed and ask the user to update location name
    */
    private void saveEntry3() {
        SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        String location_name_from_preferences = sharedPreferences.getString("location_name", null);
        // If the location is not given or the user opened existing entry, just continue.
        if (location_name_from_preferences == null
                || location_name_from_preferences.isEmpty()
                || !isNewEntry()) {
            saveEntry4();
        } else {
            // If the user selected the location name we should check if he left the location.
            // or if he is still there
            viewModel.setLocation(location_name_from_preferences);
            Location old_location = new Location("");

            if (SettingsManager.getPreviousLocationLong() == null) {
                // For the first time, just write the coordinates in the SettingsManager.
                SettingsManager.setPreviousLocationLong(viewModel.getLongitudeString());
                SettingsManager.setPreviousLocationLat(viewModel.getLatitudeString());
                saveEntry4();
            } else {
                // It there is coordinates already saved, read them and compare to the current location.
                old_location.setLongitude(Double.parseDouble(SettingsManager.getPreviousLocationLong()));
                old_location.setLatitude(Double.parseDouble(SettingsManager.getPreviousLocationLat()));
                Location current_location = new Location("");
                current_location.setLongitude(Double.parseDouble(viewModel.getLongitudeString()));
                current_location.setLatitude(Double.parseDouble(viewModel.getLatitudeString()));
                double distance = old_location.distanceTo(current_location);

                if (distance > 3000) {
                    AlertDialog.Builder builder = new AlertDialog.Builder(this);
                    builder.setMessage(getString(R.string.location_changed,
                                    viewModel.getLocation().getValue()))
                            .setCancelable(false)
                            .setTitle(R.string.location_changed_title)

                            // If a user choose to update location name
                            .setPositiveButton(getString(R.string.update_location_name), (dialog, id) -> {
                                SettingsManager.setPreviousLocationLong(viewModel.getLongitudeString());
                                SettingsManager.setPreviousLocationLat(viewModel.getLatitudeString());
                                dialog.dismiss();

                                AlertDialog.Builder builder1 = new AlertDialog.Builder(this);
                                builder1.setTitle(R.string.location);

                                View view = getLayoutInflater().inflate(R.layout.dialog_edit_text, null);
                                TextInputEditText input = view.findViewById(R.id.textInputEditTextInput);
                                input.setText(location_name_from_preferences);
                                input.setInputType(InputType.TYPE_CLASS_TEXT);

                                builder1.setView(view);
                                builder1.setCancelable(false);
                                builder1.setPositiveButton(R.string.ok, (dialog1, which) -> {
                                    SharedPreferences.Editor editor = sharedPreferences.edit();
                                    if (input.getText() != null) {
                                        String new_location_name = input.getText().toString();
                                        if (new_location_name.isEmpty()) {
                                            SettingsManager.setPreviousLocationLong(null);
                                            SettingsManager.setPreviousLocationLat(null);
                                            viewModel.setLocation(new_location_name);
                                        }
                                        editor.putString("location_name", new_location_name);
                                    } else {
                                        SettingsManager.setPreviousLocationLong(null);
                                        SettingsManager.setPreviousLocationLat(null);
                                        editor.putString("location_name", "");
                                        viewModel.setLocation(null);
                                    }
                                    editor.apply();
                                    dialog1.dismiss();
                                    saveEntry4();
                                });
                                builder1.show();
                            })

                            // If a user chooses to keep the current location name
                            .setNeutralButton(getString(R.string.keep_location_name), (dialog, id) -> {
                                // Update location within the settings to the current one
                                SettingsManager.setPreviousLocationLong(viewModel.getLongitudeString());
                                SettingsManager.setPreviousLocationLat(viewModel.getLatitudeString());
                                dialog.dismiss();
                                saveEntry4();
                            })

                            // If the user chooses to remove location name
                            .setNegativeButton(getString(R.string.remove_location_name), (dialog, id) -> {
                                SharedPreferences.Editor editor = sharedPreferences.edit();
                                editor.putString("location_name", null);
                                editor.apply();
                                SettingsManager.setPreviousLocationLong(null);
                                SettingsManager.setPreviousLocationLat(null);
                                viewModel.setLocation(null);
                                dialog.dismiss();
                                saveEntry4();
                            });
                    final AlertDialog alert = builder.create();
                    alert.show();
                } else {
                    saveEntry4();
                }
            }
        }
    }

    /*
    /  PART 4: Prepare entry and check if both male and female entries should be created
    */
    private void saveEntry4() {
        viewModel.setComment(binding.textInputEditTextComment.getText() != null
                ? binding.textInputEditTextComment.getText().toString() : "");
        viewModel.setStage((binding.textInputEditTextStages.getTag() != null)
                ? Long.parseLong(binding.textInputEditTextStages.getTag().toString()) : null);
        viewModel.setCauseOfDeath((binding.textInputEditTextDeathComment.getText() != null)
                ? binding.textInputEditTextDeathComment.getText().toString() : "");
        viewModel.setHabitat(binding.textInputEditTextHabitat.getText() != null
                ? binding.textInputEditTextHabitat.getText().toString() : "");
        viewModel.setFoundOn(binding.editTextFoundOn.getText() != null
                ? binding.editTextFoundOn.getText().toString() : "");

        long entry_id = saveEntryToObjectBox();

        // Finish the Activity
        Intent intent = new Intent();
        intent.putExtra("IS_NEW_ENTRY", isNewEntry());
        intent.putExtra("ENTRY_ID", entry_id);
        boolean isDuplicate = getIntent().getBooleanExtra("IS_DUPLICATED_ENTRY", false);
        intent.putExtra("IS_DUPLICATED_ENTRY", isDuplicate);
        setResult(RESULT_OK, intent);
        finish();
        Toast.makeText(this, getString(R.string.saved), Toast.LENGTH_SHORT).show();
    }

    private long saveEntryToObjectBox() {
        EntryDb entry = viewModel.getObservation();

        // Don't loose updates if entry is changed
        if (entry != null && entry.getId() != 0) {
            EntryDb stored = ObjectBoxHelper.getObservationById(entry.getId());
            if (stored != null) {
                entry.setEditVersion(stored.getEditVersion() + 1);
            }
        }

        long entryId = ObjectBoxHelper.setObservation(entry);
        EntryDb savedEntry = ObjectBoxHelper.getObservationById(entryId);

        if (savedEntry != null) {
            // 1. Identify images that needs to be deleted
            List<PhotoDb> photosInDatabase = new ArrayList<>(savedEntry.photos);
            List<PhotoDb> photosInViewModel = viewModel.getPhotos().getValue();

            for (PhotoDb dbPhoto : photosInDatabase) {
                boolean existsInViewModel = false;
                if (photosInViewModel != null) {
                    for (PhotoDb vmPhoto : photosInViewModel) {
                        if (dbPhoto.getId() == vmPhoto.getId() && dbPhoto.getId() != 0) {
                            existsInViewModel = true;
                            break;
                        }
                    }
                }

                if (!existsInViewModel) {
                    Log.d(TAG, "Removing photo " + dbPhoto.getId() + " no longer in ViewModel.");
                    deleteImageFile(dbPhoto.getLocalPath());
                    ObjectBoxHelper.removePhoto(dbPhoto.getId());
                }
            }

            // 2. Add photos to the entry
            savedEntry.photos.clear();
            if (photosInViewModel != null && !photosInViewModel.isEmpty()) {
                savedEntry.photos.addAll(photosInViewModel);
                for (PhotoDb p : photosInViewModel) {
                    Log.d(TAG, "The photo license ID is " + p.getLicenseId());
                }
            }
            ObjectBoxHelper.setObservation(savedEntry);
        }
        return entryId;
    }

    private Long getAtlasCode() {
        String[] atlas_codes = {getString(R.string.atlas_code_0), getString(R.string.atlas_code_1), getString(R.string.atlas_code_2),
                getString(R.string.atlas_code_3), getString(R.string.atlas_code_4), getString(R.string.atlas_code_5),
                getString(R.string.atlas_code_6), getString(R.string.atlas_code_7), getString(R.string.atlas_code_8),
                getString(R.string.atlas_code_9), getString(R.string.atlas_code_10), getString(R.string.atlas_code_11),
                getString(R.string.atlas_code_12), getString(R.string.atlas_code_13), getString(R.string.atlas_code_14),
                getString(R.string.atlas_code_15), getString(R.string.atlas_code_16)};
        String atlas_code = binding.textInputEditTextAtlasCode.getText() != null
                ? binding.textInputEditTextAtlasCode.getText().toString() : null;
        int atlas_code_id = Arrays.asList(atlas_codes).indexOf(atlas_code);
        if (atlas_code_id == -1) {
            Log.i(TAG, "Atlas code is not selected.");
            return null;
        } else {
            Log.i(TAG, "Setting the atlas code to: " + atlas_code_id);
            return (long) atlas_code_id;
        }
    }

    private Boolean isStageAvailable(Long taxonID) {
        // When the taxon is not selected from the list its value is null and there is no stage.
        if (taxonID == null) {
            return false;
        }
        // When the taxon is selected from the list we should query SQL to see if there is a stage.
        else {
            int size = ObjectBoxHelper.getStagesForTaxonIdCount(taxonID);
            return size != 0;
        }
    }

    private void getStageForTaxon() {
        if (viewModel.getTaxonId() != null) {
            TaxonDb taxon = ObjectBoxHelper.getTaxonById(viewModel.getTaxonId());
            if (taxon == null) {
                Log.e(TAG, "Taxon is null, could not save it!");
                return;
            }
            String stages = taxon.getStages();
            if (stages == null || stages.trim().isEmpty()) {
                binding.textInputEditTextStages.setEnabled(false);
                Log.d(TAG, "Stage list from selectedTaxon is null or empty for taxon " + getLatinName() + ".");
            } else {
                String[] all_stages_ids = stages.split(";");
                if (all_stages_ids.length != 0) {
                    final String[] all_stages_names = new String[all_stages_ids.length + 1];
                    all_stages_names[0] = getString(R.string.not_selected);
                    for (int i = 0; i < all_stages_ids.length; i++) {
                        StageDb stage = ObjectBoxHelper.getStageById(Long.parseLong(all_stages_ids[i]));
                        if (stage != null) {
                            all_stages_names[i + 1] = Localisation.getStageLocale(this, stage.getName());
                        }
                    }

                    AlertDialog.Builder builder = new AlertDialog.Builder(this);
                    builder.setItems(all_stages_names, (DialogInterface dialogInterface, int i) -> {
                        binding.textInputEditTextStages.setText(all_stages_names[i]);
                        if (i == 0) {
                            binding.textInputEditTextStages.setTag(null); // If no stage selected
                            viewModel.setStage(null);
                        } else {
                            binding.textInputEditTextStages.setTag(all_stages_ids[i - 1]);
                            viewModel.setStage(Long.parseLong(all_stages_ids[i - 1]));
                            Log.d(TAG, "Setting stage to: " + all_stages_ids[i - 1]);
                        }
                    });
                    builder.show();
                    Log.d(TAG, "Available stages for " + getLatinName() + " include: " + Arrays.toString(all_stages_names));

                } else {
                    binding.textInputEditTextStages.setEnabled(false);
                    Log.d(TAG, "Stage list from GreenDao is empty for taxon " + getLatinName() + ".");
                }
            }
        }
    }

    private void getAtlasCodeForList() {
        final String[] atlas_codes = {getString(R.string.not_selected),
                getString(R.string.atlas_code_0), getString(R.string.atlas_code_1),
                getString(R.string.atlas_code_2), getString(R.string.atlas_code_3),
                getString(R.string.atlas_code_4), getString(R.string.atlas_code_5),
                getString(R.string.atlas_code_6), getString(R.string.atlas_code_7),
                getString(R.string.atlas_code_8), getString(R.string.atlas_code_9),
                getString(R.string.atlas_code_10), getString(R.string.atlas_code_11),
                getString(R.string.atlas_code_12), getString(R.string.atlas_code_13),
                getString(R.string.atlas_code_14), getString(R.string.atlas_code_15),
                getString(R.string.atlas_code_16)};
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setItems(atlas_codes, (dialogInterface, i)
                -> binding.textInputEditTextAtlasCode.setText(atlas_codes[i]));
        builder.show();
    }

    private String setAtlasCode(int index) {
        final String[] atlas_codes = {getString(R.string.atlas_code_0), getString(R.string.atlas_code_1), getString(R.string.atlas_code_2),
                getString(R.string.atlas_code_3), getString(R.string.atlas_code_4), getString(R.string.atlas_code_5),
                getString(R.string.atlas_code_6), getString(R.string.atlas_code_7), getString(R.string.atlas_code_8),
                getString(R.string.atlas_code_9), getString(R.string.atlas_code_10), getString(R.string.atlas_code_11),
                getString(R.string.atlas_code_12), getString(R.string.atlas_code_13), getString(R.string.atlas_code_14),
                getString(R.string.atlas_code_15), getString(R.string.atlas_code_16)};
        return atlas_codes[index];
    }

    private void showMap() {
        Intent intent = new Intent(this, ActivityMap.class);
        // If location is not loaded put some location on the map at the Balkan
        Bundle bundle = new Bundle();
        if (viewModel.getLatitude() == null || viewModel.getLatitude() == 0) {
            bundle.putDouble("LATITUDE", 0);
            bundle.putDouble("LONGITUDE", 0);
        } else {
            bundle.putDouble("LATITUDE", viewModel.getLatitude());
            bundle.putDouble("LONGITUDE", viewModel.getLongitude());
        }
        if (viewModel.getRoundedAccuracy() != null) {
            bundle.putDouble("ACCURACY", viewModel.getRoundedAccuracy());
        } else {
            bundle.putDouble("ACCURACY", 0);
        }
        bundle.putDouble("ELEVATION", viewModel.getRoundedElevation());
        bundle.putString("LOCATION", viewModel.getLocation().getValue());
        intent.putExtras(bundle);
        openMap.launch(intent);
    }

    private void disablePhotoButtons(Boolean disable) {
        binding.imageViewPhotoFromGallery.setEnabled(!disable);
        binding.imageViewPhotoFromCamera.setEnabled(!disable);
        if (disable) {
            binding.imageViewPhotoFromGallery.setImageAlpha(20);
            binding.imageViewPhotoFromCamera.setImageAlpha(20);
        } else {
            binding.imageViewPhotoFromGallery.setImageAlpha(255);
            binding.imageViewPhotoFromCamera.setImageAlpha(255);
        }
    }

    private void takePhoto() {
        // For Android <= P we need permission to write external storage
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            // If permission already granted
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                takePhotoFromCamera();
            }

            // If permission was denied before
            else if (ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA) ||
                    ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                AlertDialog.Builder builder = new AlertDialog.Builder(this);
                builder.setMessage(R.string.request_file_camera_permissions)
                        .setCancelable(false)
                        .setPositiveButton(getString(R.string.yes), (dialog, id) -> {
                            String[] perm = new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.CAMERA};
                            requestCameraAndWriteExternalStoragePermissions.launch(perm);
                        })
                        .setNegativeButton(getString(R.string.no), (dialog, id) -> dialog.dismiss());
                AlertDialog alert = builder.create();
                alert.show();
            }

            // If permission is asked for the first time
            else {
                String[] perm = new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.CAMERA};
                requestCameraAndWriteExternalStoragePermissions.launch(perm);
            }
        }

        // For recent android we don’t need a permit for external storage
        else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                takePhotoFromCamera();
            } else if (ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA)) {
                AlertDialog.Builder builder = new AlertDialog.Builder(this);
                builder.setMessage(R.string.request_camera_permissions)
                        .setCancelable(false)
                        .setPositiveButton(getString(R.string.yes), (dialog, id) -> requestCameraPermission.launch(Manifest.permission.CAMERA))
                        .setNegativeButton(getString(R.string.no), (dialog, id) -> dialog.dismiss());
                AlertDialog alert = builder.create();
                alert.show();
            } else {
                requestCameraPermission.launch(Manifest.permission.CAMERA);
            }
        }
    }

    // Taking pictures from camera
    private final ActivityResultLauncher<Uri> takePictureFromCamera = registerForActivityResult(
            new ActivityResultContracts.TakePicture(),
            new ActivityResultCallback<>() {
                @Override
                public void onActivityResult(Boolean result) {
                    if (result) {
                        Log.i(TAG, "Camera returned picture.");
                        resizeAndDisplayImage(viewModel.getCurrentImage());
                    }
                }
            }
    );

    private void takePhotoFromCamera() {
        Uri current_image = FileManipulation.newExternalDocumentFile(this, null, ".jpg");
        viewModel.setCurrentImage(current_image);
        takePictureFromCamera.launch(current_image);
    }

    private final ActivityResultLauncher<PickVisualMediaRequest> pickSingleImage = registerForActivityResult(
            new LocationAwarePickVisualMedia(), uri -> {
                if (uri != null) {
                    resizeAndDisplayImage(uri);
                    handlePickedPhotoData(uri);
                }
            });

    ActivityResultLauncher<PickVisualMediaRequest> pickMultipleImages = registerForActivityResult(
            new LocationAwarePickMultipleVisualMedia(), photoPicker -> {
                if (!photoPicker.isEmpty()) {
                    int allowedImages = getEmptyImageSlots();
                    if (photoPicker.size() > allowedImages) {
                        Toast.makeText(this,
                                getString(R.string.limit_photo1) + " " + photoPicker.size() + " " +
                                        getString(R.string.limit_photo2) + " " + allowedImages + " " +
                                        getString(R.string.limit_photo3), Toast.LENGTH_LONG).show();
                    }

                    PhotoUtils.PhotoLocation photoLocation = null;
                    Calendar photoDate = null;
                    for (Uri uri : photoPicker) {
                        resizeAndDisplayImage(uri);

                        // Issues #27/#30: offer the photo's location and date when
                        // they differ from the entry data. Only the first photo
                        // carrying each value is considered, so the user is asked
                        // at most once for location and once for date.
                        if (photoLocation == null) {
                            photoLocation = readPhotoLocation(uri);
                        }
                        if (photoDate == null) {
                            photoDate = readPhotoDate(uri);
                        }
                    }
                    promptForPhotoLocation(photoLocation);
                    promptForPhotoDate(photoDate);
                } else {
                    Toast.makeText(this, getString(R.string.no_photo_selected), Toast.LENGTH_LONG).show();
                }
            });

    /**
     * Opens the system photo picker, making sure the app is allowed to read
     * location metadata from the picked photos.
     * <p>
     * Reading GPS data from a picked photo requires the ACCESS_MEDIA_LOCATION
     * runtime permission (Google issue 243294058). Because that is a dangerous
     * permission the system shows its own consent dialog, so no dialog of our
     * own is needed while the permission is still grantable:
     * <ul>
     *   <li>already granted -&gt; open the picker straight away;</li>
     *   <li>not granted yet -&gt; ask through the standard system dialog and open
     *       the picker whichever way the user answers, because photos remain
     *       usable without the permission (only their GPS data is missing);</li>
     *   <li>permanently denied -&gt; the system no longer shows a dialog, so offer
     *       to open the app's settings instead.</li>
     * </ul>
     */
    private void openGalleryPicker() {
        if (hasMediaLocationPermission()) {
            launchGalleryPicker();
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // The permission was added in API 29. Requesting it is the only way
            // to obtain it; the result is handled in onRequestPermissionsResult.
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.ACCESS_MEDIA_LOCATION},
                    REQUEST_MEDIA_LOCATION_PERMISSION);
        } else {
            // No such permission before Android 10 - the picker never redacts GPS.
            launchGalleryPicker();
        }
    }

    /** Whether Biologer may read location data from media on this device. */
    private boolean hasMediaLocationPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_MEDIA_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Offers to open Biologer's settings after ACCESS_MEDIA_LOCATION has been
     * denied for good, i.e. the system will no longer show its consent dialog.
     * Cancelling still opens the picker - the permission only affects whether
     * the coordinates stored in the photo can be read.
     */
    private void showMediaLocationSettingsDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.media_location_rationale_title)
                .setMessage(R.string.media_location_rationale)
                .setCancelable(false)
                .setPositiveButton(R.string.open_settings, (dialog, which) ->
                        startActivity(new Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", getPackageName(), null))))
                .setNegativeButton(R.string.cancel, (dialog, which) ->
                        // Let the user pick the photo anyway - only the
                        // location data will be missing.
                        launchGalleryPicker())
                .show();
    }

    /** Launches the system photo picker. */
    private void launchGalleryPicker() {
        int emptySlots = getEmptyImageSlots();
        if (emptySlots == 1) {
            // Use the single picker contract
            pickSingleImage.launch(new PickVisualMediaRequest.Builder()
                    .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                    .build());
        } else if (emptySlots > 1) {
            // Use the multiple picker contract
            pickMultipleImages.launch(new PickVisualMediaRequest.Builder()
                    .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                    .setMaxItems(emptySlots)
                    .build());
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == REQUEST_MEDIA_LOCATION_PERMISSION) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                launchGalleryPicker();
            } else if (ActivityCompat.shouldShowRequestPermissionRationale(this,
                    Manifest.permission.ACCESS_MEDIA_LOCATION)) {
                // Denied for now, but the system will ask again next time. Do not
                // nag: open the picker and carry on without the photo's GPS data.
                Log.d(TAG, "ACCESS_MEDIA_LOCATION denied for now; picked photos "
                        + "may not carry location data.");
                launchGalleryPicker();
            } else {
                // Permanently denied - the request above returned without showing
                // any dialog, so point the user to the app's settings.
                Log.d(TAG, "ACCESS_MEDIA_LOCATION permanently denied.");
                showMediaLocationSettingsDialog();
            }
        }
    }

    private ExifInterface getExifData(Uri imageUri) throws IOException {
        ExifInterface exifData = null;
        InputStream imageStream = openPhotoStream(imageUri);
        if (imageStream != null) {
            exifData = new ExifInterface(imageStream);
            imageStream.close();
        }
        return exifData;
    }

    /**
     * Opens a stream for the picked photo. Tries the original (unredacted)
     * file first - required to read GPS EXIF - but falls back to the sanitized
     * copy the picker serves when original access is not allowed. The
     * provider throws either {@link SecurityException} or
     * {@link UnsupportedOperationException} ("Require original is only
     * supported ... when location sharing is explicitly granted"), so both -
     * and any other failure - must be caught to avoid crashing the app.
     */
    private InputStream openPhotoStream(Uri imageUri) throws IOException {
        Uri originalUri = PhotoUtils.getUnredactedUri(this, imageUri);
        try {
            return getContentResolver().openInputStream(originalUri);
        } catch (Exception e) {
            Log.d(TAG, "Could not open original photo (" + e.getClass().getSimpleName()
                    + "); falling back to sanitized copy.");
            return getContentResolver().openInputStream(imageUri);
        }
    }

    /**
     * Reads the location and date embedded in a picked photo (issue #27/#30)
     * and offers them to the user when they differ from the entry data.
     */
    private void handlePickedPhotoData(Uri uri) {
        promptForPhotoLocation(readPhotoLocation(uri));
        promptForPhotoDate(readPhotoDate(uri));
    }

    /**
     * Reads the GPS location of a picked photo. First the EXIF data is tried,
     * then a MediaStore query is used as a fallback, which works around the
     * system photo picker's GPS stripping (Google issue 243294058) when the
     * app holds the ACCESS_MEDIA_LOCATION permission.
     * <p>
     * MediaStore exposes no accuracy column, so the coordinate precision read
     * from EXIF is lost on the fallback path.
     */
    private PhotoUtils.PhotoLocation readPhotoLocation(Uri uri) {
        try {
            PhotoUtils.PhotoLocation coords = PhotoUtils.getGpsLocation(getExifData(uri));
            if (coords != null) {
                return coords;
            }
        } catch (IOException e) {
            Log.e(TAG, "Could not read EXIF data from picked photo.", e);
        }
        PhotoUtils.MediaStoreData mediaStoreData = PhotoUtils.getMediaStoreData(this, uri);
        if (mediaStoreData != null && mediaStoreData.latitude != null && mediaStoreData.longitude != null
                // (0.0, 0.0) means "no location" - never a real coordinate.
                && !(mediaStoreData.latitude == 0.0 && mediaStoreData.longitude == 0.0)) {
            Log.d(TAG, "Location read from MediaStore fallback: "
                    + mediaStoreData.latitude + ", " + mediaStoreData.longitude);
            return new PhotoUtils.PhotoLocation(
                    mediaStoreData.latitude, mediaStoreData.longitude, null, null);
        }
        Log.d(TAG, "No location data available for picked photo " + uri
                + " (EXIF missing or zeroed, MediaStore fallback empty - "
                + "check the ACCESS_MEDIA_LOCATION permission).");
        return null;
    }

    /**
     * Reads the capture date of a picked photo, first from EXIF data and then
     * from MediaStore as a fallback (see {@link #readPhotoLocation(Uri)}).
     */
    private Calendar readPhotoDate(Uri uri) {
        try {
            Calendar exifDate = PhotoUtils.getPhotoDateTime(getExifData(uri));
            if (exifDate != null) {
                return exifDate;
            }
        } catch (IOException e) {
            Log.e(TAG, "Could not read EXIF data from picked photo.", e);
        }
        PhotoUtils.MediaStoreData mediaStoreData = PhotoUtils.getMediaStoreData(this, uri);
        if (mediaStoreData != null && mediaStoreData.dateTakenMillis > 0) {
            Calendar calendar = Calendar.getInstance();
            calendar.setTimeInMillis(mediaStoreData.dateTakenMillis);
            return calendar;
        }
        return null;
    }

    /**
     * Offers the photo's location to the user when it differs from the current
     * entry coordinates by more than {@link #PHOTO_LOCATION_THRESHOLD_METERS}
     * (issue #27). When the user has checked "Always do this", the photo's
     * location is applied without asking.
     */
    private void promptForPhotoLocation(PhotoUtils.PhotoLocation photoLocation) {
        if (photoLocation == null) {
            return;
        }
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(this);
        LatLng current = viewModel.getCoordinates().getValue();
        boolean hasCurrentCoordinates = current != null
                && (current.latitude != 0 || current.longitude != 0);
        if (hasCurrentCoordinates) {
            float[] results = new float[1];
            Location.distanceBetween(current.latitude, current.longitude,
                    photoLocation.latitude, photoLocation.longitude, results);
            if (results[0] <= PHOTO_LOCATION_THRESHOLD_METERS) {
                return;
            }
        }
        if (preferences.getBoolean(PREF_ALWAYS_USE_PHOTO_LOCATION, false)) {
            applyPhotoLocation(photoLocation);
            return;
        }
        showPhotoDataChoiceDialog(
                getString(R.string.photo_location_prompt),
                PREF_ALWAYS_USE_PHOTO_LOCATION,
                () -> applyPhotoLocation(photoLocation),
                // Hand the coordinates back to the GPS in case an earlier photo
                // had already switched the device location off.
                this::resumeDeviceLocationUpdates,
                R.string.use_photo_location,
                R.string.use_device_location
        );
    }

    /**
     * Offers the photo's date and time to the user when they differ from the
     * entry date by more than {@link #PHOTO_DATE_THRESHOLD_MILLIS} (issue #30).
     * When the user has checked "Always do this", the photo's date is applied
     * without asking.
     */
    private void promptForPhotoDate(Calendar photoDate) {
        if (photoDate == null) {
            return;
        }
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(this);
        Calendar current = viewModel.getCalendar().getValue();
        if (current != null && Math.abs(current.getTimeInMillis() - photoDate.getTimeInMillis())
                <= PHOTO_DATE_THRESHOLD_MILLIS) {
            return;
        }
        if (preferences.getBoolean(PREF_ALWAYS_USE_PHOTO_DATE, false)) {
            applyPhotoDate(photoDate);
            return;
        }
        showPhotoDataChoiceDialog(
                getString(R.string.photo_date_prompt),
                PREF_ALWAYS_USE_PHOTO_DATE,
                () -> applyPhotoDate(photoDate),
                null,
                R.string.use_photo_date,
                R.string.use_device_date
        );
    }

    /**
     * Applies the coordinates stored in a picked photo to the entry.
     * <p>
     * The device GPS is switched off at the same time: it keeps delivering
     * fixes while this screen is open, and every one of them would otherwise
     * overwrite the coordinates the user just chose (issue #3). The precision
     * and the altitude recorded in the photo replace the device ones, or become
     * unknown when the photo does not store them.
     */
    private void applyPhotoLocation(PhotoUtils.PhotoLocation photoLocation) {
        viewModel.setLocationFromPhoto(true);
        stopDeviceLocationUpdates();
        viewModel.setCoordinates(new LatLng(photoLocation.latitude, photoLocation.longitude));
        viewModel.setAccuracy(photoLocation.accuracy);
        if (photoLocation.altitude != null) {
            viewModel.setElevation(photoLocation.altitude);
        } else {
            // No altitude in the photo - do not keep the one measured at the
            // device, it belongs to a different place.
            viewModel.setElevation(null);
            updateElevationFromApi(photoLocation.latitude, photoLocation.longitude);
        }
        Log.d(TAG, "Location from photo applied: " + photoLocation.latitude + ", "
                + photoLocation.longitude + "; accuracy: " + photoLocation.accuracy
                + "; altitude: " + photoLocation.altitude);
    }

    private void applyPhotoDate(Calendar photoDate) {
        viewModel.setCalendar(photoDate);
        Log.d(TAG, "Date from photo applied: " + DateHelper.getLocalizedCalendarDate(photoDate));
    }

    /**
     * Shows a dialog asking whether the photo's data should be used, with an
     * "Always do this" checkbox. When checked, the choice is remembered in
     * SharedPreferences and future photos are applied without asking.
     *
     * @param onKeepDeviceData runs when the user keeps the device data; may be
     *                         null. Used to hand control back to the device GPS
     *                         after it was stopped for a previously chosen photo
     *                         location.
     */
    private void showPhotoDataChoiceDialog(String message, String alwaysKey, Runnable onUsePhotoData,
            Runnable onKeepDeviceData,
            @StringRes int usePhotoText, @StringRes int keepDeviceText) {
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_photo_data_choice, null);
        TextView messageView = dialogView.findViewById(R.id.textViewPhotoDataMessage);
        CheckBox checkBox = dialogView.findViewById(R.id.checkBoxAlwaysUsePhotoData);
        messageView.setText(message);

        new AlertDialog.Builder(this)
                .setView(dialogView)
                .setPositiveButton(usePhotoText, (dialog, which) -> {
                    if (checkBox.isChecked()) {
                        PreferenceManager.getDefaultSharedPreferences(this).edit()
                                .putBoolean(alwaysKey, true)
                                .apply();
                    }
                    onUsePhotoData.run();
                })
                .setNegativeButton(keepDeviceText, (dialog, which) -> {
                    if (onKeepDeviceData != null) {
                        onKeepDeviceData.run();
                    }
                })
                .show();
    }

    private final ActivityResultLauncher<Intent> openMap = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            new ActivityResultCallback<>() {
                @Override
                public void onActivityResult(ActivityResult result) {
                    // The map coordinates are authoritative too - keep the GPS from
                    // overwriting them.
                    viewModel.setLocationFromPhoto(false);
                    stopDeviceLocationUpdates();
                    if (result.getData() != null) {
                        viewModel.setCoordinates(getLatLongFromMap(result));
                        viewModel.setAccuracy(getAccuracyFromMap(result));
                        viewModel.setElevation(getElevationFromMap(result));
                        viewModel.setLocation(getLocationNameFromMap(result));
                        Log.d(TAG, "Map returned this result: " + getLatLongFromMap(result));
                        viewModel.setLocationFromTheMap(true);
                    }
                }
            });

    private int getEmptyImageSlots() {
        int currentCount = 0;
        if (viewModel.getPhotos().getValue() != null) {
            currentCount = viewModel.getPhotos().getValue().size();
        }
        return 3 - currentCount;
    }

    /**
     * Stops delivering device location fixes to this screen. Used when the
     * coordinates come from a picked photo, whose GPS must not be overwritten by
     * a later fix (issue #3).
     */
    private void stopDeviceLocationUpdates() {
        if (locationManager != null && locationListener != null) {
            locationManager.removeUpdates(locationListener);
            Log.d(TAG, "Device location updates stopped.");
        }
    }

    /**
     * Hands the coordinates back to the device GPS after they were taken from a
     * photo, so that a later fix updates the entry again.
     */
    private void resumeDeviceLocationUpdates() {
        if (!viewModel.isLocationFromPhoto()) {
            return;
        }
        Log.d(TAG, "Device location resumed after the user kept it.");
        getLocation(100, 2);
    }

    // Function used to retrieve the location
    private void getLocation(int time, int distance) {
        // An explicit request for the device location always wins over a
        // location previously taken from a photo.
        viewModel.setLocationFromPhoto(false);
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, time, distance, locationListener);
        }

        else if (ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.ACCESS_FINE_LOCATION) ||
                ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(this);
            Log.d(TAG, "User already selected permissions for GPS location.");
            if (preferences.getBoolean("ask_location", true)) {
                Log.d(TAG, "Asking user weather to use location or not.");
                AlertDialog.Builder builder = new AlertDialog.Builder(this);
                builder.setMessage(R.string.request_location_permissions)
                        .setCancelable(false)
                        .setPositiveButton(getString(R.string.yes), (dialog, id) -> {
                            String[] perm = new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
                            requestLocationPermissions.launch(perm);
                        })
                        .setNegativeButton(getString(R.string.no), (dialog, id) -> {
                            SharedPreferences.Editor editor = preferences.edit();
                            editor.putBoolean("ask_location", false);
                            editor.apply();
                            dialog.dismiss();
                        });
                AlertDialog alert = builder.create();
                alert.show();
            }
        }

        else {
            String[] perm = new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION};
            requestLocationPermissions.launch(perm);
        }
    }

    // Show the message if the taxon is not chosen from the taxonomic list
    protected void buildAlertMessageInvalidTaxon() {
        final AlertDialog.Builder builder_taxon = new AlertDialog.Builder(ActivityObservation.this);
        builder_taxon.setMessage(getString(R.string.invalid_taxon_name))
                .setCancelable(false)
                .setPositiveButton(getString(R.string.save_anyway), (dialog, id) -> {
                    // Save custom taxon with no ID.
                    // Just send null ID and do the rest in entryChecker.
                    saveEntry2();
                    dialog.dismiss();
                })
                .setNegativeButton(getString(R.string.cancel), (dialog, id) -> dialog.dismiss());
        final AlertDialog alert = builder_taxon.create();
        alert.show();
    }

    // Show the message if the location is not loaded
    protected void buildAlertMessageNoCoordinates() {
        final AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setMessage(getString(R.string.location_is_zero))
                .setCancelable(false)
                .setPositiveButton(getString(R.string.wait), (dialog, id) -> {
                    getLocation(0, 0);
                    dialog.dismiss();
                })
                .setNegativeButton(getString(R.string.cancel), (dialog, id) -> {
                    finish();
                    deleteUnsavedImages();
                });
        final AlertDialog alert = builder.create();
        alert.show();
    }

    protected void buildAlertMessageImpreciseCoordinates() {
        final AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setMessage(getString(R.string.unprecise_coordinates))
                .setCancelable(false)
                .setPositiveButton(getString(R.string.wait), (dialog, id) -> {
                    getLocation(0, 0);
                    dialog.dismiss();
                })
                .setNegativeButton(getString(R.string.save_anyway), (dialog, id) -> {
                    // Save the taxon
                    saveEntry3();
                });
        final AlertDialog alert = builder.create();
        alert.show();
    }

    // Get Location if user refresh the view
    @Override
    public void onRefresh() {
        if (isNewEntry()) {
            binding.swipeRefreshLayout.setRefreshing(true);
            getLocation(0, 0);
            binding.swipeRefreshLayout.setRefreshing(false);
        } else {
            final AlertDialog.Builder builder = new AlertDialog.Builder(this);
            builder.setMessage(getString(R.string.gps_update))
                    .setCancelable(false)
                    .setPositiveButton(getString(R.string.yes), (dialog, id) -> {
                        binding.swipeRefreshLayout.setRefreshing(true);
                        getLocation(0, 0);
                        binding.swipeRefreshLayout.setRefreshing(false);
                    })
                    .setNegativeButton(getString(R.string.no), (dialog, id) -> {
                        dialog.cancel();
                        binding.swipeRefreshLayout.setRefreshing(false);
                    });
            final AlertDialog alert = builder.create();
            alert.show();
        }
    }

    private void deleteUnsavedImages() {
        List<PhotoDb> photos = viewModel.getPhotos().getValue();
        if (photos != null) {
            for (PhotoDb photo : photos) {
                // ID = 0 for new images
                if (photo.getId() == 0) {
                    deleteImageFile(photo.getLocalPath());
                    Log.d(TAG, "Unsaved new image deleted: " + photo.getLocalPath());
                }
            }
        }
    }

    private String getLatinName() {
        String entered_taxon_name = binding.autoCompleteTextViewSpeciesName.getText().toString();
        return entered_taxon_name.split(" \\(")[0];
    }

    private void fillObservationTypes() {
        List<ObservationTypesDb> list = ObjectBoxHelper.getObservationTypes();
        long number_of_observation_types = list.size();

        Log.d(TAG, "Filling types of observations with " + Localisation.getLocaleScript() + " script names. Total of " + number_of_observation_types + " entries.");

        for (int i = 0; i < number_of_observation_types; i++) {
            ObservationTypesDb observation_type =  list.get(i);
            String slug = observation_type.getSlug();
            int observation_id = (int)observation_type.getObservationId();

            if (slug.equals("observed") || slug.equals("photographed")) {
                Log.d(TAG, "Ignoring Chip for " + slug + " with ID " + observation_type.getObservationId());
            } else {
                Log.d(TAG, "Adding Chip for " + slug + " with ID " + observation_type.getObservationId());
                Chip chip = new Chip(this);
                // This selects the type of Chip to add. We are adding Filter Chips that are checkable.
                ChipDrawable chipDrawable = ChipDrawable.createFromAttributes(this, null, 0, R.style.Widget_MaterialComponents_Chip_Filter);
                chip.setChipDrawable(chipDrawable);
                chip.setId(observation_id);
                chip.setTag(slug);
                chip.setText(observation_type.getName());
                Set<Integer> ids = viewModel.getObservationTypes();
                chip.setChecked(ids.contains(observation_id));
                chip.setOnCheckedChangeListener((compoundButton, b) -> {
                    String text = (String) compoundButton.getTag();
                    int id = compoundButton.getId();
                    if (compoundButton.isChecked()) {
                        Log.d(TAG, "Chip button \"" + text + "\" selected, ID: " + id);
                        viewModel.addObservationType(id);
                    } else {
                        Log.d(TAG, "Chip button \"" + text + "\" deselected, ID: " + id);
                        viewModel.removeObservationType(id);
                    }
                });
                binding.chipGroupObservationTypes.addView(chip);
                if (slug.equals("call")) {
                    viewModel.setCallTagIndex(binding.chipGroupObservationTypes.getChildCount() - 1);
                    Log.d(TAG, "The index number of the call chip is " + viewModel.getCallTagIndex());
                }
            }

        }
    }

    private final ActivityResultLauncher<String[]> requestLocationPermissions =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), (Map<String, Boolean> isGranted) -> {
                        boolean flag = isGranted.containsValue(false);
                        if (!flag) {
                            getLocation(100, 2);
                        } else {
                            Toast.makeText(this, "No permission to take picture from camera, field observations will have no images.", Toast.LENGTH_LONG).show();
                        }
                    }
            );

    private final ActivityResultLauncher<String> requestCameraPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> {
                        if (isGranted) {
                            takePhotoFromCamera();
                        } else {
                            Toast.makeText(this, "No permission to take picture from camera, field observations will have no images.", Toast.LENGTH_LONG).show();
                        }
                    }
            );

    private final ActivityResultLauncher<String[]> requestCameraAndWriteExternalStoragePermissions =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), (Map<String, Boolean> isGranted) -> {
                        boolean flag = isGranted.containsValue(false);
                        if (!flag) {
                            takePhotoFromCamera();
                        } else {
                            Toast.makeText(this, getString(R.string.no_permission_camera), Toast.LENGTH_LONG).show();
                        }
                    }
            );

    @SuppressWarnings({"deprecation", "RedundantSuppression"})
    public LatLng getLatLongFromMap(ActivityResult result) {
        if (result.getData() != null) {
            if (result.getData().getExtras() != null) {
                String latitude = result.getData().getExtras().getString("google_map_lat");
                String longitude = result.getData().getExtras().getString("google_map_long");
                if (latitude != null && longitude != null) {
                    Log.i(TAG, "LonLat: " + longitude + "; " + latitude + ".");
                    return new LatLng(Double.parseDouble(latitude), Double.parseDouble(longitude));
                }
            }
        }
        return null;
    }

    public Double getAccuracyFromMap(ActivityResult result) {
        if (result.getData() != null) {
            if (result.getData().getExtras() != null) {
                return Double.valueOf(Objects.requireNonNull(result.getData().getExtras().getString("google_map_accuracy"), "Map accuracy must not be null!"));
            }
        }
        return null;
    }

    public Double getElevationFromMap(ActivityResult result) {
        if (result.getData() != null && result.getData().getExtras() != null) {
            String elevStr = result.getData().getExtras().getString("google_map_elevation");
            if (elevStr != null && !elevStr.trim().isEmpty()) {
                try {
                    double val = Double.parseDouble(elevStr.trim());
                    return val > 0 ? val : null;
                } catch (NumberFormatException e) {
                    return null;
                }
            }
        }
        return null;
    }

    public String getLocationNameFromMap(ActivityResult result) {
        if (result.getData() != null) {
            if (result.getData().getExtras() != null) {
                return result.getData().getExtras().getString("google_map_location_name");
            }
        }
        return null;
    }

    private void resizeAndDisplayImage(Uri uri) {
        OneTimeWorkRequest resizeRequest = PreparePhotosWorker.buildRequest(uri.toString());

        WorkManager.getInstance(this).enqueue(resizeRequest);

        WorkManager.getInstance(this)
                .getWorkInfoByIdLiveData(resizeRequest.getId())
                .observe(this, workInfo -> {
                    if (workInfo != null && workInfo.getState().isFinished()) {
                        if (workInfo.getState() == WorkInfo.State.SUCCEEDED) {
                            String s = workInfo.getOutputData()
                                    .getString(PreparePhotosWorker.KEY_OUTPUT_URI);
                            if (s != null) {
                                PhotoDb newPhoto = new PhotoDb();
                                newPhoto.setLocalPath(s);
                                newPhoto.setLicenseId(ObjectBoxHelper.getImageLicense());
                                viewModel.addPhoto(newPhoto);
                            }
                        } else if (workInfo.getState() == WorkInfo.State.FAILED) {
                            Toast.makeText(this,
                                    getString(R.string.image_resize_error),
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
    }

    private void deletePhotoAt(int index) {
        List<PhotoDb> currentPhotos = viewModel.getPhotos().getValue();
        if (currentPhotos != null && currentPhotos.size() > index) {
            PhotoDb photo = currentPhotos.get(index);
            // Instantly delete image file if the photo was not saved previously
            if (photo.getId() == 0) {
                deleteImageFile(photo.getLocalPath());
            }

            viewModel.removePhoto(index);
            Log.i(TAG, "Photo removed from UI list at index " + index + ".");
        }
    }

    private void openPhotoAt(int index) {
        List<PhotoDb> currentPhotos = viewModel.getPhotos().getValue();
        if (currentPhotos != null && currentPhotos.size() > index) {
            String path = currentPhotos.get(index).getLocalPath();
            if (path != null) {
                Log.i(TAG, "Opening image: " + path);
                viewImage(path);
            }
        } else {
            Toast.makeText(this, R.string.no_image_to_view, Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * A {@link ActivityResultContracts.PickVisualMedia} contract that asks the
     * system photo picker to share the location metadata of the selected photos
     * through {@link MediaStore#EXTRA_REQUEST_LOCATION_METADATA_ACCESS}.
     * <p>
     * The AndroidX {@code PickVisualMediaRequest} builder (activity 1.13.1) has
     * no API for arbitrary intent extras, so {@link #createIntent} is overridden
     * to add it. The extra only exists from Android 17.1 onwards; on older
     * releases it is simply ignored, and the ACCESS_MEDIA_LOCATION permission
     * alone is what unlocks the GPS data (see
     * {@link PhotoUtils#getUnredactedUri}). The user still makes the final
     * choice in the picker UI, which is why no dialog of our own is shown.
     */
    private class LocationAwarePickVisualMedia extends ActivityResultContracts.PickVisualMedia {
        @Override
        public Intent createIntent(Context context, PickVisualMediaRequest input) {
            Intent intent = super.createIntent(context, input);
            return addLocationMetadataExtra(intent);
        }
    }

    /**
     * Multi-image counterpart of {@link LocationAwarePickVisualMedia}; see there
     * for the rationale behind overriding {@link #createIntent}.
     */
    private class LocationAwarePickMultipleVisualMedia
            extends ActivityResultContracts.PickMultipleVisualMedia {
        @Override
        public Intent createIntent(Context context, PickVisualMediaRequest input) {
            Intent intent = super.createIntent(context, input);
            return addLocationMetadataExtra(intent);
        }
    }

    /**
     * Adds the picker's location-metadata extra when it is both supported by the
     * platform and meaningful, i.e. when Biologer holds the permission needed to
     * read the metadata anyway. Without the permission the picker would have
     * nothing to share.
     */
    private Intent addLocationMetadataExtra(Intent intent) {
        if (hasMediaLocationPermission()
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            intent.putExtra(MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, true);
        }
        return intent;
    }
}