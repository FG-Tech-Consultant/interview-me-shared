import React from 'react';
import { Autocomplete, TextField, CircularProgress } from '@mui/material';
import { useTranslation } from 'react-i18next';
import { locationApi, type LocationAutocompleteResult, type LocationType } from '../../api/locationApi';

export interface LocationValue {
  displayName: string;
  geonamesId?: number | null;
  countryIso2?: string | null;
  admin1Code?: string | null;
  latitude?: number | null;
  longitude?: number | null;
}

interface Props {
  value: LocationValue | null;
  onChange: (value: LocationValue | null) => void;
  type?: LocationType;
  country?: string;
  label?: string;
  placeholder?: string;
  required?: boolean;
  disabled?: boolean;
  /** data-testid root — child option uses `${testId}-option-${idx}`. */
  testId?: string;
}

/**
 * Wave 30 — reusable autocomplete bound to /api/v1/locations/autocomplete.
 *
 * - 300ms debounce on the query.
 * - freeSolo: user can type a free-text label even when no suggestion
 *   matches (resilient to API-down situations).
 * - On API failure, swallows the error and falls back to free-text mode.
 *
 * Used by JobPostingFormPage, CompanyProfilePage, ProfileEditorPage.
 */
const DEBOUNCE_MS = 300;

export const LocationAutocompleteInput: React.FC<Props> = ({
  value,
  onChange,
  type = 'city',
  country,
  label,
  placeholder,
  required,
  disabled,
  testId = 'location-autocomplete',
}) => {
  const { t } = useTranslation('location');
  const [inputValue, setInputValue] = React.useState(value?.displayName ?? '');
  const [options, setOptions] = React.useState<LocationAutocompleteResult[]>([]);
  const [loading, setLoading] = React.useState(false);
  const [error, setError] = React.useState(false);

  // 300ms debounced query
  React.useEffect(() => {
    if (!inputValue || inputValue.trim().length < 2) {
      setOptions([]);
      return;
    }
    const handle = setTimeout(async () => {
      setLoading(true);
      setError(false);
      try {
        const results = await locationApi.autocomplete(inputValue.trim(), type, country);
        setOptions(results);
      } catch (e) {
        setError(true);
        setOptions([]);
      } finally {
        setLoading(false);
      }
    }, DEBOUNCE_MS);
    return () => clearTimeout(handle);
  }, [inputValue, type, country]);

  // Sync external value -> internal input on prop change.
  React.useEffect(() => {
    if (value && value.displayName !== inputValue) {
      setInputValue(value.displayName);
    }
  }, [value]); // eslint-disable-line react-hooks/exhaustive-deps

  return (
    <Autocomplete<LocationAutocompleteResult, false, false, true>
      freeSolo
      options={options}
      loading={loading}
      disabled={disabled}
      filterOptions={(x) => x}
      getOptionLabel={(option) => (typeof option === 'string' ? option : option.displayLabel)}
      isOptionEqualToValue={(opt, val) =>
        typeof val === 'string' ? false : opt.geonamesId === val.geonamesId
      }
      inputValue={inputValue}
      onInputChange={(_, newInput, reason) => {
        setInputValue(newInput);
        if (reason === 'clear') {
          onChange(null);
        } else if (reason === 'input') {
          // Free-text typing — call onChange with displayName only (no
          // structured fields). Caller can persist this as legacy free
          // text. When user selects a suggestion below, structured
          // fields will be populated.
          onChange(newInput ? { displayName: newInput } : null);
        }
      }}
      onChange={(_, selected) => {
        if (typeof selected === 'string' || selected == null) {
          onChange(selected ? { displayName: selected } : null);
          return;
        }
        onChange({
          displayName: selected.displayLabel,
          geonamesId: selected.geonamesId,
          countryIso2: selected.countryIso2,
          admin1Code: selected.admin1Code,
          latitude: selected.latitude,
          longitude: selected.longitude,
        });
      }}
      renderOption={(props, option, { index }) => (
        <li {...props} data-testid={`${testId}-option-${index}`} key={`${option.geonamesId}-${index}`}>
          {option.displayLabel}
        </li>
      )}
      renderInput={(params) => (
        <TextField
          {...params}
          label={label ?? t('label')}
          placeholder={placeholder ?? t('searchPlaceholder')}
          required={required}
          error={error}
          helperText={error ? t('errorFallback') : undefined}
          inputProps={{ ...params.inputProps, 'data-testid': `${testId}-input` }}
          InputProps={{
            ...params.InputProps,
            endAdornment: (
              <>
                {loading ? <CircularProgress color="inherit" size={16} /> : null}
                {params.InputProps.endAdornment}
              </>
            ),
          }}
        />
      )}
      data-testid={testId}
    />
  );
};
