import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link as RouterLink } from 'react-router-dom';
import { Box, Button, Checkbox, Collapse, FormControlLabel, Link, Stack, Typography } from '@mui/material';
import VerifiedUserOutlinedIcon from '@mui/icons-material/VerifiedUserOutlined';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';
import ExpandLessIcon from '@mui/icons-material/ExpandLess';

/**
 * Single-checkbox required-consent block for data-collection surfaces
 * (registration + the anonymous leave-contact / quick-fit / visitor-identify
 * flows). One tick accepts Privacy + Terms + the AI-processing disclosure at
 * once; "Read all here" expands the three documents, each linking to its exact
 * versioned legal page. Kept to one checkbox on purpose — three separate boxes
 * read as heavy/scary. Terms §7 + the Privacy "AI processing" section describe
 * AI processing, so the AI item's "Read" link points at the Privacy Policy.
 */

const DOCS: { key: 'privacy' | 'terms' | 'ai'; href: string }[] = [
  { key: 'privacy', href: '/legal/privacy' },
  { key: 'terms', href: '/legal/terms' },
  { key: 'ai', href: '/legal/privacy' },
];

interface Props {
  checked: boolean;
  onChange: (checked: boolean) => void;
  /** Show the "Answers are AI-generated…" disclaimer under the block. */
  showAiDisclaimer?: boolean;
  /** data-testid prefix; e.g. `${testIdPrefix}-checkbox`, `-readall`, `-block`. */
  testIdPrefix: string;
}

export default function ConsentChecklist({ checked, onChange, showAiDisclaimer, testIdPrefix }: Props) {
  const { t } = useTranslation('legal');
  const [open, setOpen] = useState(false);
  return (
    <Box
      data-testid={`${testIdPrefix}-block`}
      sx={{ border: 1, borderColor: 'divider', borderRadius: 1.5, bgcolor: 'action.hover', p: 2 }}
    >
      <Stack direction="row" alignItems="center" spacing={1} sx={{ mb: 0.5 }}>
        <VerifiedUserOutlinedIcon fontSize="small" color="primary" />
        <Typography variant="subtitle2" fontWeight={700}>
          {t('consent.checklist.eyebrow')}
        </Typography>
      </Stack>
      <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 1 }}>
        {t('consent.checklist.intro')}
      </Typography>

      <FormControlLabel
        sx={{ alignItems: 'flex-start', m: 0 }}
        control={
          <Checkbox
            checked={checked}
            onChange={(e) => onChange(e.target.checked)}
            size="small"
            sx={{ pt: 0.25 }}
            inputProps={{
              'aria-label': 'accept privacy, terms and AI processing',
              // @ts-expect-error MUI's input attrs don't type data-* but Playwright needs it
              'data-testid': `${testIdPrefix}-checkbox`,
            }}
          />
        }
        label={
          <Typography variant="caption" color="text.secondary" sx={{ lineHeight: 1.4 }}>
            {t('consent.checklist.combined')}
          </Typography>
        }
      />

      <Box sx={{ pl: 3.5 }}>
        <Button
          variant="text"
          size="small"
          disableRipple
          onClick={() => setOpen((o) => !o)}
          endIcon={open ? <ExpandLessIcon /> : <ExpandMoreIcon />}
          data-testid={`${testIdPrefix}-readall`}
          sx={{ px: 0, minWidth: 0, textTransform: 'none', fontSize: 12 }}
        >
          {t('consent.checklist.readAll')}
        </Button>
        <Collapse in={open}>
          <Stack spacing={0.5} sx={{ mt: 0.5, mb: 0.5 }} data-testid={`${testIdPrefix}-details`}>
            {DOCS.map(({ key, href }) => (
              <Typography key={key} variant="caption" color="text.secondary">
                {`• ${t(`consent.checklist.${key}`)} `}
                <Link component={RouterLink} to={href} target="_blank" rel="noopener">
                  {t('consent.checklist.read')}
                </Link>
              </Typography>
            ))}
          </Stack>
        </Collapse>
      </Box>

      {showAiDisclaimer && (
        <Typography
          variant="caption"
          color="text.secondary"
          sx={{ display: 'block', mt: 1, fontStyle: 'italic' }}
          data-testid={`${testIdPrefix}-ai-disclaimer`}
        >
          {t('consent.checklist.aiDisclaimer')}
        </Typography>
      )}
    </Box>
  );
}
