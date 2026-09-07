import React from 'react';
import {
  Box, FormControl, FormControlLabel, FormLabel, Radio, RadioGroup,
  Switch, Typography,
} from '@mui/material';
import { useTranslation } from 'react-i18next';
import {
  LocationAutocompleteInput, type LocationValue,
} from '../location/LocationAutocompleteInput';
import { WORK_MODELS } from './wizardConstants';

interface Props {
  locationDisplay: string;
  countryIso2: string;
  admin1Code: string;
  onLocationChange: (display: string, countryIso2: string, admin1Code: string) => void;
  workModel: string;
  onWorkModelChange: (value: string) => void;
  openToRelocation: boolean;
  onOpenToRelocationChange: (value: boolean) => void;
}

/**
 * Wave 31 — wizard step 3. Location autocomplete (Wave 30) + work
 * model + relocation toggle. Picking a location populates
 * countryIso2 / admin1Code which feed step 4's salary call.
 */
export const WorkModelPicker: React.FC<Props> = ({
  locationDisplay, countryIso2, admin1Code, onLocationChange,
  workModel, onWorkModelChange,
  openToRelocation, onOpenToRelocationChange,
}) => {
  const { t } = useTranslation('jobWizard');

  const locationValue: LocationValue | null = locationDisplay
    ? { displayName: locationDisplay, countryIso2, admin1Code }
    : null;

  return (
    <Box sx={{ display: 'flex', flexDirection: 'column', gap: 3 }}>
      <Typography variant="h6">{t('step3.title')}</Typography>
      <LocationAutocompleteInput
        value={locationValue}
        onChange={(v) => onLocationChange(
          v?.displayName ?? '',
          v?.countryIso2 ?? '',
          v?.admin1Code ?? '',
        )}
        type="city"
        label={t('step3.locationLabel') as string}
        testId="wizard-location-autocomplete"
      />
      <FormControl>
        <FormLabel>{t('step3.workModelLabel')}</FormLabel>
        <RadioGroup
          row
          value={workModel}
          onChange={(e) => onWorkModelChange(e.target.value)}
        >
          {WORK_MODELS.map((m) => (
            <FormControlLabel
              key={m}
              value={m}
              control={<Radio data-testid={`wizard-workmodel-${m}`} />}
              label={t(`step3.workModel.${m}`, { defaultValue: m }) as string}
            />
          ))}
        </RadioGroup>
      </FormControl>
      <FormControlLabel
        control={
          <Switch
            checked={openToRelocation}
            onChange={(e) => onOpenToRelocationChange(e.target.checked)}
            data-testid="wizard-relocation-toggle"
          />
        }
        label={t('step3.relocationLabel') as string}
      />
    </Box>
  );
};
