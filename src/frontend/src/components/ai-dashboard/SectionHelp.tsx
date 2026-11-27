import { useId, useState, type ReactNode } from 'react';
import { Box, IconButton, Popover, Typography } from '@mui/material';
import HelpOutlineIcon from '@mui/icons-material/HelpOutline';
import { useTranslation } from 'react-i18next';

/**
 * Spec 057 — small "?" next to a section or KPI title. Click (not hover) so it works on touch
 * screens and in presentations; the popover explains what the numbers are, where they come from
 * and how to read them. `text` may hold several paragraphs separated by blank lines.
 */
export default function SectionHelp({ title, text, testId }: { title?: string; text: ReactNode; testId?: string }) {
  const { t } = useTranslation('aiDashboard');
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const id = useId();
  const paragraphs = typeof text === 'string' ? text.split(/\n\s*\n/) : null;
  return (
    <>
      <IconButton
        size="small"
        aria-label={t('help.aria', { title: title ?? '' })}
        aria-describedby={anchor ? id : undefined}
        onClick={(e) => setAnchor(e.currentTarget)}
        data-testid={testId}
        sx={{ ml: 0.5, p: 0.25, color: 'text.secondary', verticalAlign: 'middle' }}
      >
        <HelpOutlineIcon sx={{ fontSize: 18 }} />
      </IconButton>
      <Popover
        id={id}
        open={Boolean(anchor)}
        anchorEl={anchor}
        onClose={() => setAnchor(null)}
        anchorOrigin={{ vertical: 'bottom', horizontal: 'left' }}
        transformOrigin={{ vertical: 'top', horizontal: 'left' }}
        slotProps={{ paper: { sx: { maxWidth: 'min(420px, calc(100vw - 32px))', p: 2 } } }}
      >
        {title && (
          <Typography variant="subtitle2" sx={{ mb: 1 }}>
            {title}
          </Typography>
        )}
        {paragraphs ? (
          paragraphs.map((p, i) => (
            <Typography key={i} variant="body2" sx={{ mb: i < paragraphs.length - 1 ? 1 : 0, whiteSpace: 'pre-line' }}>
              {p}
            </Typography>
          ))
        ) : (
          <Box>{text}</Box>
        )}
      </Popover>
    </>
  );
}
