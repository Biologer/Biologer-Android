package org.biologer.biologer.gui;

import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import org.biologer.biologer.R;
import org.biologer.biologer.helpers.WindDirectionAdapter;
import org.biologer.biologer.helpers.WeatherValidator;
import org.biologer.biologer.viewmodels.TimedCountViewModel;
import org.biologer.biologer.databinding.FragmentTimedCountAdditionalDataBinding;

import java.util.HashMap;
import java.util.Map;

public class FragmentTimedCountAdditionalData extends Fragment {
    private static final String TAG = "Biologer.TimedCountFr";
    private FragmentTimedCountAdditionalDataBinding binding;
    private final Map<EditText, Integer> defaultTextColors = new HashMap<>();
    TimedCountViewModel viewModel;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = FragmentTimedCountAdditionalDataBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        // Capture the text colors the theme actually applied to each field,
        // so they can be restored after an error is cleared. The theme's
        // textColorPrimary is a ColorStateList resource, so it cannot be
        // resolved reliably with TypedValue.data (which yields the resource
        // ID instead of the color).
        captureDefaultTextColors();

        setupTemperatureField();
        setupCloudinessField();
        setupWindSpeedField();
        setupWindDirectionField();
        setupPressureField();
        setupHumidityField();
        setupHabitatField();
        setupCommentField();
    }

    private void captureDefaultTextColors() {
        defaultTextColors.put(binding.editTextTemperature, binding.editTextTemperature.getCurrentTextColor());
        defaultTextColors.put(binding.editTextCloudiness, binding.editTextCloudiness.getCurrentTextColor());
        defaultTextColors.put(binding.editTextWindSpeed, binding.editTextWindSpeed.getCurrentTextColor());
        defaultTextColors.put(binding.edittextPressure, binding.edittextPressure.getCurrentTextColor());
        defaultTextColors.put(binding.editTextHumidity, binding.editTextHumidity.getCurrentTextColor());
    }

    // ---- Temperature ----

    private void setupTemperatureField() {
        Double temperature = viewModel.getTemperatureData().getValue();
        if (temperature != null) {
            binding.editTextTemperature.setText(String.valueOf(temperature));
        }
        binding.editTextTemperature.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                String newValue = s.toString();
                if (!newValue.isEmpty()) {
                    try {
                        Double temperature = Double.valueOf(newValue);
                        String error = WeatherValidator.validateTemperature(temperature);
                        if (error != null) {
                            setFieldError(binding.editTextTemperature, requireContext().getString(R.string.error_temperature_range));
                        } else {
                            clearFieldError(binding.editTextTemperature);
                            viewModel.setTemperatureData(temperature);
                        }
                    } catch (NumberFormatException e) {
                        Log.e(TAG, "Invalid number format: " + newValue);
                    }
                } else {
                    viewModel.setTemperatureData(null);
                    clearFieldError(binding.editTextTemperature);
                }
            }
        });
    }

    // ---- Cloud cover ----

    private void setupCloudinessField() {
        Integer cloudiness = viewModel.getCloudinessData().getValue();
        if (cloudiness != null) {
            binding.editTextCloudiness.setText(String.valueOf(cloudiness));
        }
        binding.editTextCloudiness.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                String newValue = s.toString();
                if (!newValue.isEmpty()) {
                    try {
                        Integer cloudinessValue = Integer.valueOf(newValue);
                        String error = WeatherValidator.validateCloudCover(cloudinessValue);
                        if (error != null) {
                            setFieldError(binding.editTextCloudiness, requireContext().getString(R.string.error_cloud_cover_range));
                        } else {
                            clearFieldError(binding.editTextCloudiness);
                            viewModel.setCloudinessData(cloudinessValue);
                        }
                    } catch (NumberFormatException e) {
                        Log.e(TAG, "Invalid number format: " + newValue);
                    }
                } else {
                    clearFieldError(binding.editTextCloudiness);
                    viewModel.setCloudinessData(null);
                }
            }
        });
    }

    // ---- Wind speed ----

    private void setupWindSpeedField() {
        Integer windSpeed = viewModel.getWindSpeedData();
        if (windSpeed != null) {
            binding.editTextWindSpeed.setText(String.valueOf(windSpeed));
        }
        binding.editTextWindSpeed.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                String newValue = s.toString();
                if (!newValue.isEmpty()) {
                    try {
                        Integer windSpeedValue = Integer.valueOf(newValue);
                        String error = WeatherValidator.validateWindSpeed(windSpeedValue);
                        if (error != null) {
                            setFieldError(binding.editTextWindSpeed, requireContext().getString(R.string.error_wind_speed_range));
                        } else {
                            clearFieldError(binding.editTextWindSpeed);
                            viewModel.setWindSpeedData(windSpeedValue);
                        }
                    } catch (NumberFormatException e) {
                        Log.e(TAG, "Invalid number format: " + newValue);
                    }
                } else {
                    clearFieldError(binding.editTextWindSpeed);
                    viewModel.setWindSpeedData(null);
                }
            }
        });
    }

    // ---- Wind direction ----

    private void setupWindDirectionField() {
        WindDirectionAdapter adapter = new WindDirectionAdapter(requireContext());
        Spinner spinner = binding.spinnerWindDirection;
        spinner.setAdapter(adapter);

        // Set the current selection based on stored value
        String currentDirection = viewModel.getWindDirectionData();
        int currentPosition = adapter.getPositionForCode(currentDirection);
        spinner.setSelection(currentPosition);

        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String code = adapter.getCodeAtPosition(position);
                if (code == null || code.isEmpty()) {
                    viewModel.setWindDirectionData(null);
                } else {
                    viewModel.setWindDirectionData(code);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                // Do nothing
            }
        });
    }

    // ---- Atmospheric pressure ----

    private void setupPressureField() {
        Integer pressure = viewModel.getPressureData();
        if (pressure != null) {
            binding.edittextPressure.setText(String.valueOf(pressure));
        }
        binding.edittextPressure.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                String newValue = s.toString();
                if (!newValue.isEmpty()) {
                    try {
                        Integer pressureValue = Integer.valueOf(newValue);
                        String error = WeatherValidator.validateAtmosphericPressure(pressureValue);
                        if (error != null) {
                            setFieldError(binding.edittextPressure, requireContext().getString(R.string.error_atmospheric_pressure_min));
                        } else {
                            clearFieldError(binding.edittextPressure);
                            viewModel.setPressureData(pressureValue);
                        }
                    } catch (NumberFormatException e) {
                        Log.e(TAG, "Invalid number format: " + newValue);
                    }
                } else {
                    clearFieldError(binding.edittextPressure);
                    viewModel.setPressureData(null);
                }
            }
        });
    }

    // ---- Humidity ----

    private void setupHumidityField() {
        Integer humidity = viewModel.getHumidityData();
        if (humidity != null) {
            binding.editTextHumidity.setText(String.valueOf(humidity));
        }
        binding.editTextHumidity.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                String newValue = s.toString();
                if (!newValue.isEmpty()) {
                    try {
                        Integer humidityValue = Integer.valueOf(newValue);
                        String error = WeatherValidator.validateHumidity(humidityValue);
                        if (error != null) {
                            setFieldError(binding.editTextHumidity, requireContext().getString(R.string.error_humidity_range));
                        } else {
                            clearFieldError(binding.editTextHumidity);
                            viewModel.setHumidityData(humidityValue);
                        }
                    } catch (NumberFormatException e) {
                        Log.e(TAG, "Invalid number format: " + newValue);
                    }
                } else {
                    clearFieldError(binding.editTextHumidity);
                    viewModel.setHumidityData(null);
                }
            }
        });
    }

    // ---- Habitat ----

    private void setupHabitatField() {
        String habitat = viewModel.getHabitatData();
        if (habitat != null) {
            binding.editTextHabitat.setText(habitat);
        }
        binding.editTextHabitat.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                String newValue = s.toString();
                if (!newValue.isEmpty()) {
                    viewModel.setHabitatData(newValue);
                } else {
                    viewModel.setHabitatData(null);
                }
            }
        });
    }

    // ---- Comment ----

    private void setupCommentField() {
        String comment = viewModel.getCommentData();
        if (comment != null) {
            binding.editTextComment.setText(comment);
        }
        binding.editTextComment.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                String newValue = s.toString();
                if (!newValue.isEmpty()) {
                    viewModel.setCommentData(newValue);
                } else {
                    viewModel.setCommentData(null);
                }
            }
        });
    }

    // ---- Validation visual helpers ----

    /**
     * Highlights the field in red and shows the error as a hint.
     */
    private void setFieldError(EditText editText, String error) {
        editText.setHint(error);
        editText.setHintTextColor(Color.RED);
        editText.setTextColor(Color.RED);
    }

    /**
     * Clears the error styling and restores the default hint.
     */
    private void clearFieldError(EditText editText) {
        editText.setHintTextColor(defaultHintColor());
        Integer defaultColor = defaultTextColors.get(editText);
        if (defaultColor != null) {
            editText.setTextColor(defaultColor);
        }
        // Restore the original hint based on the field's tag or default
        editText.setHint(R.string.empty);
    }

    private int defaultHintColor() {
        // Use a neutral gray for hints
        return Color.parseColor("#808080");
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(TimedCountViewModel.class);
    }

    /**
     * A base TextWatcher that only requires implementing afterTextChanged.
     */
    private abstract static class SimpleTextWatcher implements TextWatcher {
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {}
    }
}