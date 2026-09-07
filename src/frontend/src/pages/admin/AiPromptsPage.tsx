import React, { useEffect, useMemo, useState } from 'react';
import {
  Box,
  Typography,
  Paper,
  List,
  ListItemButton,
  ListItemText,
  ListSubheader,
  Chip,
  TextField,
  Button,
  Divider,
  CircularProgress,
  Alert,
  Stack,
} from '@mui/material';
import EditIcon from '@mui/icons-material/Edit';
import RestoreIcon from '@mui/icons-material/Restore';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { aiPromptsApi, AiPromptSlot } from '../../api/aiPromptsApi';
import { useToast } from '../../hooks/useToast';

const MAX_PROMPT_LENGTH = 32_768;

const RECRUITER_SLOTS: AiPromptSlot[] = [
  'JOB_DESCRIPTION',
  'SALARY_EXPLAINER',
  'FIT_CHAT_PERSONA',
  'AGENT_DISAMBIGUATION',
  'LINKEDIN_POST_DRAFT',
  'COLD_OUTREACH',
];

const CAREER_SLOTS: AiPromptSlot[] = [
  'LINKEDIN_PROFILE_SCORER',
  'CAREER_POSITIONING',
  'CAREER_HEADLINE',
  'CAREER_ABOUT',
  'CAREER_EXPERIENCE_REWRITE',
  'CAREER_KEYWORDS_ATS',
  'CAREER_FEATURED_CASES',
  'CAREER_BANNER_PROMPTS',
  'CAREER_CV_BUILDER',
  'CAREER_OUTREACH',
  'CAREER_INTERVIEW_PREP',
  'CAREER_CONTENT_STRATEGY',
  'CAREER_GUARDIAN',
];

/**
 * Wave 35 / Spec 033 + Wave 40 / Spec 040 — Tenant-editable AI prompts admin page.
 *
 * Left: sidebar of slots grouped by subsystem (Recruiter-side / Career Assistant)
 * with "Customized" badge per row.
 * Right: read-only default reference (collapsed) + editable override.
 * Save / Reset / Cancel actions per slot.
 */
const AiPromptsPage: React.FC = () => {
  const { t } = useTranslation('aiPrompts');
  const { t: tCommon } = useTranslation('common');
  const queryClient = useQueryClient();
  const toast = useToast();

  const [selected, setSelected] = useState<AiPromptSlot | null>(null);
  const [editorValue, setEditorValue] = useState('');

  const slotsQuery = useQuery({
    queryKey: ['ai-prompts', 'list'],
    queryFn: aiPromptsApi.list,
  });

  const detailQuery = useQuery({
    queryKey: ['ai-prompts', 'detail', selected],
    queryFn: () => aiPromptsApi.get(selected!),
    enabled: Boolean(selected),
  });

  useEffect(() => {
    if (detailQuery.data) {
      setEditorValue(detailQuery.data.overridePrompt ?? detailQuery.data.defaultPrompt);
    }
  }, [detailQuery.data]);

  // Default-pick the first slot once the list loads.
  useEffect(() => {
    if (!selected && slotsQuery.data && slotsQuery.data.length > 0) {
      setSelected(slotsQuery.data[0].slot);
    }
  }, [slotsQuery.data, selected]);

  const saveMutation = useMutation({
    mutationFn: (params: { slot: AiPromptSlot; text: string }) =>
      aiPromptsApi.save(params.slot, params.text),
    onSuccess: () => {
      toast.success(tCommon('saved', { defaultValue: 'Saved successfully' }));
      queryClient.invalidateQueries({ queryKey: ['ai-prompts'] });
    },
    onError: (err: { response?: { data?: { message?: string } } }) => {
      toast.error(err?.response?.data?.message || tCommon('savingFailed', { defaultValue: 'Save failed' }));
    },
  });

  const resetMutation = useMutation({
    mutationFn: (slot: AiPromptSlot) => aiPromptsApi.reset(slot),
    onSuccess: () => {
      toast.success(t('resetDone', { defaultValue: 'Reset to default' }));
      queryClient.invalidateQueries({ queryKey: ['ai-prompts'] });
    },
  });

  const slotLabels = useMemo<Record<AiPromptSlot, string>>(
    () => ({
      JOB_DESCRIPTION: t('slots.JOB_DESCRIPTION'),
      SALARY_EXPLAINER: t('slots.SALARY_EXPLAINER'),
      FIT_CHAT_PERSONA: t('slots.FIT_CHAT_PERSONA'),
      AGENT_DISAMBIGUATION: t('slots.AGENT_DISAMBIGUATION'),
      LINKEDIN_POST_DRAFT: t('slots.LINKEDIN_POST_DRAFT'),
      COLD_OUTREACH: t('slots.COLD_OUTREACH'),
      LINKEDIN_PROFILE_SCORER: t('slots.LINKEDIN_PROFILE_SCORER'),
      CAREER_POSITIONING: t('slots.CAREER_POSITIONING'),
      CAREER_HEADLINE: t('slots.CAREER_HEADLINE'),
      CAREER_ABOUT: t('slots.CAREER_ABOUT'),
      CAREER_EXPERIENCE_REWRITE: t('slots.CAREER_EXPERIENCE_REWRITE'),
      CAREER_KEYWORDS_ATS: t('slots.CAREER_KEYWORDS_ATS'),
      CAREER_FEATURED_CASES: t('slots.CAREER_FEATURED_CASES'),
      CAREER_BANNER_PROMPTS: t('slots.CAREER_BANNER_PROMPTS'),
      CAREER_CV_BUILDER: t('slots.CAREER_CV_BUILDER'),
      CAREER_OUTREACH: t('slots.CAREER_OUTREACH'),
      CAREER_INTERVIEW_PREP: t('slots.CAREER_INTERVIEW_PREP'),
      CAREER_CONTENT_STRATEGY: t('slots.CAREER_CONTENT_STRATEGY'),
      CAREER_GUARDIAN: t('slots.CAREER_GUARDIAN'),
    }),
    [t],
  );

  const isDirty = useMemo(() => {
    if (!detailQuery.data) return false;
    const current = detailQuery.data.overridePrompt ?? detailQuery.data.defaultPrompt;
    return editorValue !== current;
  }, [editorValue, detailQuery.data]);

  const exceedsLimit = editorValue.length > MAX_PROMPT_LENGTH;

  // Build an index from slot → summary for badge rendering
  const slotIndex = useMemo(() => {
    const idx: Partial<Record<AiPromptSlot, { customized: boolean }>> = {};
    slotsQuery.data?.forEach((s: { slot: AiPromptSlot; customized: boolean }) => { idx[s.slot] = { customized: s.customized }; });
    return idx;
  }, [slotsQuery.data]);

  const renderSlotGroup = (groupKey: string, slots: AiPromptSlot[]) => (
    <>
      <ListSubheader sx={{ lineHeight: '32px', fontSize: 11, textTransform: 'uppercase', letterSpacing: 0.5 }}>
        {t(`groups.${groupKey}`, { defaultValue: groupKey })}
      </ListSubheader>
      {slots.map((slot) => {
        const info = slotIndex[slot];
        return (
          <ListItemButton
            key={slot}
            selected={selected === slot}
            onClick={() => setSelected(slot)}
            data-testid={`ai-prompt-slot-${slot}`}
          >
            <ListItemText
              primary={slotLabels[slot]}
              secondary={slot}
              secondaryTypographyProps={{ variant: 'caption' }}
            />
            {info?.customized ? (
              <Chip
                label={t('badge.customized', { defaultValue: 'Custom' })}
                size="small"
                color="primary"
                icon={<EditIcon />}
              />
            ) : (
              <Chip
                label={t('badge.default', { defaultValue: 'Default' })}
                size="small"
                variant="outlined"
              />
            )}
          </ListItemButton>
        );
      })}
    </>
  );

  return (
    <Box>
      <Typography variant="h4" gutterBottom>
        {t('title', { defaultValue: 'AI Prompts' })}
      </Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 3 }}>
        {t('subtitle', {
          defaultValue:
            'Customize the system prompts that drive every AI flow on the platform. Empty override = platform default.',
        })}
      </Typography>

      <Stack direction={{ xs: 'column', md: 'row' }} spacing={3}>
        {/* LEFT — slot list grouped by subsystem */}
        <Paper sx={{ width: { md: 320 }, flexShrink: 0 }} data-testid="ai-prompts-list">
          {slotsQuery.isLoading && (
            <Box sx={{ p: 4, display: 'flex', justifyContent: 'center' }}>
              <CircularProgress size={20} />
            </Box>
          )}
          {slotsQuery.isError && (
            <Alert severity="error" sx={{ m: 2 }}>
              {t('loadError', { defaultValue: 'Failed to load prompt slots.' })}
            </Alert>
          )}
          {slotsQuery.data && (
            <List disablePadding dense>
              {renderSlotGroup('recruiter', RECRUITER_SLOTS)}
              <Divider />
              {renderSlotGroup('career', CAREER_SLOTS)}
            </List>
          )}
        </Paper>

        {/* RIGHT — editor */}
        <Paper sx={{ flex: 1, p: 3 }} data-testid="ai-prompts-editor">
          {!selected && (
            <Typography color="text.secondary">
              {t('pickSlot', { defaultValue: 'Pick a slot on the left to view or edit its prompt.' })}
            </Typography>
          )}

          {selected && detailQuery.isLoading && (
            <Box sx={{ display: 'flex', justifyContent: 'center', mt: 4 }}>
              <CircularProgress size={20} />
            </Box>
          )}

          {selected && detailQuery.data && (
            <>
              <Stack direction="row" spacing={2} alignItems="center" sx={{ mb: 2 }}>
                <Typography variant="h6">{slotLabels[selected]}</Typography>
                {detailQuery.data.overridePrompt ? (
                  <Chip
                    label={t('badge.customized', { defaultValue: 'Custom' })}
                    size="small"
                    color="primary"
                  />
                ) : (
                  <Chip
                    label={t('badge.default', { defaultValue: 'Using default' })}
                    size="small"
                    variant="outlined"
                  />
                )}
              </Stack>

              <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 1 }}>
                {t('platformDefault', {
                  defaultValue: 'Platform default (read-only) — copy & adjust to start your override.',
                })}
              </Typography>
              <TextField
                value={detailQuery.data.defaultPrompt}
                multiline
                rows={6}
                fullWidth
                InputProps={{ readOnly: true }}
                sx={{ mb: 2, fontFamily: 'monospace' }}
                data-testid="ai-prompt-default"
              />

              <Divider sx={{ my: 2 }} />

              <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 1 }}>
                {t('yourOverride', {
                  defaultValue:
                    'Your override (max 32768 chars). Leave equal to default and Save to keep using the default.',
                })}
              </Typography>
              <TextField
                value={editorValue}
                onChange={(e: React.ChangeEvent<HTMLInputElement>) => setEditorValue(e.target.value)}
                multiline
                rows={18}
                fullWidth
                error={exceedsLimit}
                helperText={`${editorValue.length.toLocaleString()}/${MAX_PROMPT_LENGTH.toLocaleString()}${exceedsLimit ? ' — too long' : ''}`}
                inputProps={{ 'data-testid': 'ai-prompt-editor' }}
              />

              <Stack direction="row" spacing={1} sx={{ mt: 2 }}>
                <Button
                  variant="contained"
                  color="primary"
                  disabled={!isDirty || exceedsLimit || saveMutation.isPending}
                  onClick={() =>
                    saveMutation.mutate({ slot: selected, text: editorValue })
                  }
                  data-testid="ai-prompt-save"
                >
                  {saveMutation.isPending
                    ? t('saving', { defaultValue: 'Saving…' })
                    : t('save', { defaultValue: 'Save Override' })}
                </Button>
                <Button
                  variant="outlined"
                  startIcon={<RestoreIcon />}
                  disabled={!detailQuery.data.overridePrompt || resetMutation.isPending}
                  onClick={() => resetMutation.mutate(selected)}
                  data-testid="ai-prompt-reset"
                >
                  {t('reset', { defaultValue: 'Reset to Default' })}
                </Button>
                <Button
                  variant="text"
                  disabled={!isDirty}
                  onClick={() =>
                    setEditorValue(
                      detailQuery.data.overridePrompt ?? detailQuery.data.defaultPrompt,
                    )
                  }
                  data-testid="ai-prompt-revert"
                >
                  {t('revert', { defaultValue: 'Revert' })}
                </Button>
              </Stack>
            </>
          )}
        </Paper>
      </Stack>
    </Box>
  );
};

export default AiPromptsPage;
