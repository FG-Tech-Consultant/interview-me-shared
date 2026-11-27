import { type ReactNode } from 'react';
import { Accordion, AccordionDetails, AccordionSummary, Typography } from '@mui/material';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';

/**
 * Spec 057 — the tab-wide "About these numbers" block, collapsed by default. The per-section
 * "?" (SectionHelp) carries the local explanation; this keeps the long methodology text
 * (sources, framework, alternatives, estimated vs measured) one click away for presentations.
 */
export default function CollapsibleAbout({ title, testId, children }: { title: string; testId: string; children: ReactNode }) {
  return (
    <Accordion variant="outlined" disableGutters data-testid={testId} sx={{ '&:before': { display: 'none' } }}>
      <AccordionSummary expandIcon={<ExpandMoreIcon />} data-testid={`${testId}-toggle`}>
        <Typography variant="h6" component="h2">
          {title}
        </Typography>
      </AccordionSummary>
      <AccordionDetails sx={{ pt: 0 }}>{children}</AccordionDetails>
    </Accordion>
  );
}
