import React from 'react';
import { Box, Link, Typography } from '@mui/material';
import { useTranslation } from 'react-i18next';

/**
 * Wave 30 — CC BY 4.0 attribution required by GeoNames license.
 * Mounted in PublicLayout footer; visible on every public page that
 * surfaces autocomplete-derived location data.
 */
export const LocationAttribution: React.FC = () => {
  const { t } = useTranslation('location');
  return (
    <Box sx={{ py: 1, textAlign: 'center' }} data-testid="location-attribution">
      <Typography variant="caption" color="text.secondary">
        <Link
          href={t('attributionLink')}
          target="_blank"
          rel="noopener noreferrer"
          underline="hover"
          color="inherit"
        >
          {t('attribution')}
        </Link>
      </Typography>
    </Box>
  );
};
