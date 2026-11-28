import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import {
  IconButton,
  Menu,
  MenuItem,
  Typography,
  ListItemText,
  Box,
} from '@mui/material';
import LanguageIcon from '@mui/icons-material/Language';
import { normalizeLocale, type UiLocale } from '../../constants/locales';
import { syncOwnerLocale } from '../../api/ownerLocale';

// Labels are endonyms (each language in its own name), kept in common.language.*.
const LANGUAGES: { code: UiLocale; labelKey: string; short: string }[] = [
  { code: 'en', labelKey: 'language.en', short: 'EN' },
  { code: 'pt-BR', labelKey: 'language.ptBR', short: 'PT' },
  { code: 'es', labelKey: 'language.es', short: 'ES' },
];

export default function LanguageSelector() {
  const { t, i18n } = useTranslation('common');
  const [anchorEl, setAnchorEl] = useState<null | HTMLElement>(null);

  const activeCode = normalizeLocale(i18n.language);
  const currentLang = LANGUAGES.find((l) => l.code === activeCode) || LANGUAGES[0];

  const handleClick = (event: React.MouseEvent<HTMLElement>) => {
    setAnchorEl(event.currentTarget);
  };

  const handleClose = () => {
    setAnchorEl(null);
  };

  const handleSelect = (code: string) => {
    i18n.changeLanguage(code);
    syncOwnerLocale(code);
    handleClose();
  };

  return (
    <>
      <IconButton
        color="inherit"
        onClick={handleClick}
        size="small"
        sx={{ display: 'flex', alignItems: 'center', gap: 0.5 }}
      >
        <LanguageIcon fontSize="small" />
        <Typography variant="caption" sx={{ fontWeight: 600 }}>
          {currentLang.short}
        </Typography>
      </IconButton>
      <Menu
        anchorEl={anchorEl}
        open={Boolean(anchorEl)}
        onClose={handleClose}
        anchorOrigin={{ vertical: 'bottom', horizontal: 'right' }}
        transformOrigin={{ vertical: 'top', horizontal: 'right' }}
      >
        {LANGUAGES.map((lang) => (
          <MenuItem
            key={lang.code}
            onClick={() => handleSelect(lang.code)}
            selected={lang.code === activeCode}
            data-testid={`language-option-${lang.code}`}
          >
            <ListItemText>
              <Box sx={{ display: 'flex', alignItems: 'center', gap: 1 }}>
                <Typography variant="body2" fontWeight={lang.code === activeCode ? 700 : 400}>
                  {t(lang.labelKey)}
                </Typography>
              </Box>
            </ListItemText>
          </MenuItem>
        ))}
      </Menu>
    </>
  );
}
