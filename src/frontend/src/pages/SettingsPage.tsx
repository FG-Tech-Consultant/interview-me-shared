import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { normalizeLocale } from '../constants/locales';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import {
  Container,
  Typography,
  Box,
  Paper,
  Tabs,
  Tab,
  Button,
  Alert,
  CircularProgress,
  Dialog,
  DialogTitle,
  DialogContent,
  DialogActions,
  TextField,
  Divider,
  List,
  ListItem,
  ListItemText,
  Select,
  MenuItem,
  FormControl,
  InputLabel,
  FormHelperText,
  Radio,
  RadioGroup,
  FormControlLabel,
} from '@mui/material';
import LogoutIcon from '@mui/icons-material/Logout';
import DeleteForeverIcon from '@mui/icons-material/DeleteForever';
import { getCurrentUser, logout } from '../api/auth';
import { deleteAccount } from '../api/accountApi';
import { settingsApi, AiSettingsRequest } from '../api/settingsApi';
import { byokApi, ByokProvider, MaskedByokConfig } from '../api/byokApi';
import GrantedClientsSection from '../components/settings/GrantedClientsSection';
import LinkedIdentitiesSection from '../components/settings/LinkedIdentitiesSection';
import { profileApi } from '../api/profile';
import { syncOwnerLocale } from '../api/ownerLocale';
import { checkProfanity } from '../utils/profanityChecker';

type ByokMode = 'platform' | 'own';

const BYOK_PROVIDERS: { value: ByokProvider; label: string; defaultModel: string }[] = [
  { value: 'openai', label: 'OpenAI', defaultModel: 'gpt-4o-mini' },
  { value: 'claude', label: 'Anthropic Claude', defaultModel: 'claude-3-5-sonnet-20240620' },
  { value: 'gemini', label: 'Google Gemini', defaultModel: 'gemini-1.5-flash' },
  { value: 'custom-openai', label: 'Custom OpenAI-compatible', defaultModel: '' },
];

export const SettingsPage = () => {
  const [activeTab, setActiveTab] = useState(0);
  const [deleteDialogOpen, setDeleteDialogOpen] = useState(false);
  const [confirmText, setConfirmText] = useState('');
  const [deleteError, setDeleteError] = useState<string | null>(null);
  const [aiProvider, setAiProvider] = useState<string>('');
  const [aiChatModel, setAiChatModel] = useState('');
  const [aiSaveSuccess, setAiSaveSuccess] = useState(false);
  const [aiSaveError, setAiSaveError] = useState<string | null>(null);

  // Wave 27 — agent name state
  const [agentName, setAgentName] = useState('');
  const [agentNameWarning, setAgentNameWarning] = useState<string | null>(null);
  const [agentNameSaveSuccess, setAgentNameSaveSuccess] = useState(false);
  const [agentNameSaveError, setAgentNameSaveError] = useState<string | null>(null);

  // BYOK state
  const [byokMode, setByokMode] = useState<ByokMode>('platform');
  const [byokProvider, setByokProvider] = useState<ByokProvider>('openai');
  const [byokModel, setByokModel] = useState<string>('');
  const [byokBaseUrl, setByokBaseUrl] = useState<string>('');
  const [byokApiKey, setByokApiKey] = useState<string>('');
  const [byokTestResult, setByokTestResult] = useState<{ ok: boolean; message: string } | null>(null);
  const [byokSaveSuccess, setBYokSaveSuccess] = useState(false);
  const [byokSaveError, setByokSaveError] = useState<string | null>(null);

  const { t } = useTranslation('settings');
  const { t: tCommon } = useTranslation('common');
  const { i18n } = useTranslation();
  const queryClient = useQueryClient();

  const { data: user, isLoading } = useQuery({
    queryKey: ['currentUser'],
    queryFn: getCurrentUser,
  });

  const { data: aiSettings, isLoading: isAiLoading } = useQuery({
    queryKey: ['aiSettings'],
    queryFn: settingsApi.getAiSettings,
  });

  // Wave 27 — load profile so we can show / save agentName for individual users
  const { data: myProfile } = useQuery({
    queryKey: ['myProfile'],
    queryFn: profileApi.getCurrentProfile,
    retry: false,
  });

  useEffect(() => {
    if (myProfile) {
      setAgentName(myProfile.agentName ?? '');
    }
  }, [myProfile]);

  const agentNameMutation = useMutation({
    mutationFn: async (newName: string) => {
      if (!myProfile) throw new Error('profile not loaded');
      const result = await profileApi.updateProfile(myProfile.id, {
        fullName: myProfile.fullName,
        headline: myProfile.headline ?? undefined,
        summary: myProfile.summary ?? undefined,
        location: myProfile.location ?? undefined,
        languages: myProfile.languages,
        professionalLinks: myProfile.professionalLinks,
        careerPreferences: myProfile.careerPreferences,
        defaultVisibility: myProfile.defaultVisibility,
        agentName: newName ? newName : null,
        version: myProfile.version,
      });
      return result;
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['myProfile'] });
      setAgentNameSaveSuccess(true);
      setAgentNameSaveError(null);
      setTimeout(() => setAgentNameSaveSuccess(false), 3000);
    },
    onError: (err: { response?: { data?: { code?: string; message?: string } } }) => {
      const data = err?.response?.data;
      if (data?.code === 'PROFANITY_DETECTED') {
        setAgentNameSaveError(t('errors.profanity', { defaultValue: 'Your input contains words flagged as offensive. Please choose another.' }));
      } else {
        setAgentNameSaveError(data?.message || t('errors.generic', { defaultValue: 'Failed to save' }));
      }
    },
  });

  const onAgentNameBlur = async () => {
    if (!agentName.trim()) {
      setAgentNameWarning(null);
      return;
    }
    const r = await checkProfanity(agentName);
    setAgentNameWarning(r.clean ? null : t('errors.profanity', { defaultValue: 'Contains content not allowed' }));
  };

  const { data: byokConfig, isLoading: isByokLoading } = useQuery<MaskedByokConfig | null>({
    queryKey: ['byokConfig'],
    queryFn: byokApi.getMine,
    retry: false,
  });

  useEffect(() => {
    if (aiSettings) {
      setAiProvider(aiSettings.provider ?? '');
      setAiChatModel(aiSettings.chatModel ?? '');
    }
  }, [aiSettings]);

  useEffect(() => {
    if (byokConfig) {
      setByokMode('own');
      setByokProvider(byokConfig.provider as ByokProvider);
      setByokModel(byokConfig.model ?? '');
      setByokBaseUrl(byokConfig.customBaseUrl ?? '');
    }
  }, [byokConfig]);

  const aiSettingsMutation = useMutation({
    mutationFn: (data: AiSettingsRequest) => settingsApi.updateAiSettings(data),
    onSuccess: () => {
      setAiSaveSuccess(true);
      setAiSaveError(null);
      queryClient.invalidateQueries({ queryKey: ['aiSettings'] });
    },
    onError: () => {
      setAiSaveError(t('ai.saveError'));
      setAiSaveSuccess(false);
    },
  });

  const byokSaveMutation = useMutation({
    mutationFn: byokApi.save,
    onSuccess: () => {
      setBYokSaveSuccess(true);
      setByokSaveError(null);
      setByokApiKey('');
      queryClient.invalidateQueries({ queryKey: ['byokConfig'] });
    },
    onError: (err: Error & { response?: { data?: { code?: string } } }) => {
      const code = err.response?.data?.code;
      setByokSaveError(
        code ? t(`ai.byok.testFailed.${code}`, { defaultValue: t('ai.byok.saveError') }) : err.message || t('ai.byok.saveError'),
      );
      setBYokSaveSuccess(false);
    },
  });

  const byokDeleteMutation = useMutation({
    mutationFn: byokApi.delete,
    onSuccess: () => {
      setByokMode('platform');
      setByokApiKey('');
      setByokTestResult(null);
      setBYokSaveSuccess(false);
      queryClient.invalidateQueries({ queryKey: ['byokConfig'] });
    },
  });

  const byokTestMutation = useMutation({
    mutationFn: byokApi.test,
    onSuccess: (resp) => {
      if (resp.ok) {
        setByokTestResult({ ok: true, message: t('ai.byok.testSuccess') });
      } else {
        const code = resp.error ?? 'UNKNOWN';
        const key = `ai.byok.testFailed.${code}`;
        const fallback = t('ai.byok.testFailed.unknown');
        setByokTestResult({ ok: false, message: t(key, { defaultValue: fallback }) });
      }
    },
    onError: (err: { response?: { data?: { code?: string } } }) => {
      const fallback = t('ai.byok.testFailed.unknown');
      const code = err.response?.data?.code;
      setByokTestResult({
        ok: false,
        message: code ? t(`ai.byok.testFailed.${code}`, { defaultValue: fallback }) : fallback,
      });
    },
  });

  const deleteAccountMutation = useMutation({
    mutationFn: () => deleteAccount('DELETE MY ACCOUNT'),
    onSuccess: () => {
      logout();
    },
    onError: (error: Error) => {
      setDeleteError(error.message);
    },
  });

  const handleDeleteConfirm = () => {
    if (confirmText !== 'DELETE MY ACCOUNT') {
      setDeleteError(t('dangerZone.mismatch'));
      return;
    }
    setDeleteError(null);
    deleteAccountMutation.mutate();
  };

  const handleCloseDeleteDialog = () => {
    setDeleteDialogOpen(false);
    setConfirmText('');
    setDeleteError(null);
  };

  const handleLanguageChange = (lang: string) => {
    i18n.changeLanguage(lang);
    syncOwnerLocale(lang);
  };

  const handleAiSave = () => {
    setAiSaveSuccess(false);
    setAiSaveError(null);
    aiSettingsMutation.mutate({
      provider: aiProvider || null,
      chatModel: aiChatModel || null,
    });
  };

  const handleAiReset = () => {
    setAiProvider('');
    setAiChatModel('');
    setAiSaveSuccess(false);
    setAiSaveError(null);
    aiSettingsMutation.mutate({
      provider: null,
      chatModel: null,
    });
  };

  const handleByokSave = () => {
    setBYokSaveSuccess(false);
    setByokSaveError(null);
    byokSaveMutation.mutate({
      provider: byokProvider,
      model: byokModel,
      customBaseUrl: byokProvider === 'custom-openai' ? byokBaseUrl : null,
      apiKey: byokApiKey || null,
    });
  };

  const handleByokTest = () => {
    setByokTestResult(null);
    if (!byokApiKey) {
      setByokTestResult({ ok: false, message: t('ai.byok.apiKeyRequired') });
      return;
    }
    byokTestMutation.mutate({
      provider: byokProvider,
      model: byokModel,
      customBaseUrl: byokProvider === 'custom-openai' ? byokBaseUrl : null,
      apiKey: byokApiKey,
    });
  };

  const handleByokReset = () => {
    byokDeleteMutation.mutate();
  };

  const selectedProviderDefault = aiSettings?.availableProviders.find(
    (p) => p.name === aiProvider,
  )?.defaultModel;

  const selectedByokDefault = BYOK_PROVIDERS.find((p) => p.value === byokProvider)?.defaultModel;

  if (isLoading) {
    return (
      <Box sx={{ display: 'flex', justifyContent: 'center', mt: 4 }}>
        <CircularProgress />
      </Box>
    );
  }

  return (
    <Container maxWidth="md" sx={{ mt: 4, mb: 4 }}>
      <Typography variant="h4" gutterBottom>
        {t('title')}
      </Typography>

      <Paper sx={{ mb: 3 }}>
        <Tabs
          value={activeTab}
          onChange={(_, v) => setActiveTab(v)}
          variant="scrollable"
          scrollButtons="auto"
          allowScrollButtonsMobile
        >
          <Tab label={t('tabs.account')} />
          <Tab label={t('tabs.preferences')} />
          <Tab label={t('tabs.ai')} />
        </Tabs>
      </Paper>

      {activeTab === 0 && (
        <>
          <Paper sx={{ p: 3, mb: 3 }}>
            <Typography variant="h6" gutterBottom>
              {t('account.title')}
            </Typography>
            <List disablePadding>
              <ListItem disableGutters>
                <ListItemText
                  primary={t('account.email')}
                  secondary={user?.email}
                />
              </ListItem>
              <Divider component="li" />
              <ListItem disableGutters>
                <ListItemText
                  primary={t('account.memberSince')}
                  secondary={user?.createdAt ? new Date(user.createdAt).toLocaleDateString() : tCommon('na')}
                />
              </ListItem>
            </List>
          </Paper>

          <Paper sx={{ p: 3, mb: 3 }}>
            <Typography variant="subtitle1" gutterBottom>
              {t('account.logout')}
            </Typography>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              {t('account.logoutDescription')}
            </Typography>
            <Button
              variant="outlined"
              startIcon={<LogoutIcon />}
              onClick={logout}
            >
              {t('account.logout')}
            </Button>
          </Paper>

          {/* Wave 27 — AI Agent Name (per-user) */}
          {myProfile && (
            <Paper sx={{ p: 3, mb: 3 }}>
              <Typography variant="h6" gutterBottom>
                {t('agentName.title', { defaultValue: 'AI Assistant Name' })}
              </Typography>
              <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
                {t('agentName.description', { defaultValue: 'What visitors see on your /p/{slug} page when chatting with your AI.' })}
              </Typography>
              {agentNameSaveSuccess && (
                <Alert severity="success" sx={{ mb: 2 }}>
                  {t('agentName.saved', { defaultValue: 'Saved' })}
                </Alert>
              )}
              {agentNameSaveError && (
                <Alert severity="error" sx={{ mb: 2 }} data-testid="user-agent-name-error">
                  {agentNameSaveError}
                </Alert>
              )}
              <TextField
                fullWidth
                value={agentName}
                onChange={(e) => setAgentName(e.target.value)}
                onBlur={onAgentNameBlur}
                placeholder="Bruno's Bot"
                inputProps={{ maxLength: 30 }}
                helperText={
                  agentNameWarning
                    || `${agentName.length}/30`
                }
                error={Boolean(agentNameWarning)}
                data-testid="user-agent-name-input"
                sx={{ mb: 2 }}
              />
              <Button
                variant="contained"
                disabled={agentNameMutation.isPending}
                onClick={() => agentNameMutation.mutate(agentName)}
                data-testid="user-agent-name-save"
              >
                {agentNameMutation.isPending ? <CircularProgress size={18} /> : t('agentName.save', { defaultValue: 'Save' })}
              </Button>
            </Paper>
          )}

          <LinkedIdentitiesSection hasPassword={user?.hasPassword ?? false} />

          <GrantedClientsSection />

          <Paper sx={{ p: 3, mt: 3, border: '1px solid', borderColor: 'error.main' }}>
            <Typography variant="h6" color="error" gutterBottom>
              {t('dangerZone.title')}
            </Typography>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              {t('dangerZone.description')}
            </Typography>
            <Button
              variant="outlined"
              color="error"
              startIcon={<DeleteForeverIcon />}
              onClick={() => setDeleteDialogOpen(true)}
            >
              {t('dangerZone.deleteAccount')}
            </Button>
          </Paper>
        </>
      )}

      {activeTab === 1 && (
        <Paper sx={{ p: 3 }}>
          <Typography variant="h6" gutterBottom>
            {t('preferences.title')}
          </Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            {t('preferences.languageDescription')}
          </Typography>
          <FormControl sx={{ minWidth: 200 }}>
            <InputLabel>{t('preferences.language')}</InputLabel>
            <Select
              value={normalizeLocale(i18n.language)}
              label={t('preferences.language')}
              onChange={(e) => handleLanguageChange(e.target.value)}
            >
              <MenuItem value="en">{tCommon('language.en')}</MenuItem>
              <MenuItem value="pt-BR">{tCommon('language.ptBR')}</MenuItem>
              <MenuItem value="es">{tCommon('language.es')}</MenuItem>
            </Select>
          </FormControl>
        </Paper>
      )}

      {activeTab === 2 && (
        <Paper sx={{ p: 3 }}>
          <Typography variant="h6" gutterBottom>
            {t('ai.title')}
          </Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 3 }}>
            {t('ai.description')}
          </Typography>

          {isAiLoading ? (
            <Box sx={{ display: 'flex', justifyContent: 'center', py: 4 }}>
              <CircularProgress />
            </Box>
          ) : (
            <Box sx={{ display: 'flex', flexDirection: 'column', gap: 3 }}>
              <FormControl sx={{ minWidth: 200 }}>
                <InputLabel>{t('ai.provider')}</InputLabel>
                <Select
                  value={aiProvider}
                  label={t('ai.provider')}
                  onChange={(e) => {
                    setAiProvider(e.target.value);
                    setAiChatModel('');
                    setAiSaveSuccess(false);
                  }}
                >
                  <MenuItem value="">{t('ai.systemDefault')}</MenuItem>
                  {aiSettings?.availableProviders.map((p) => (
                    <MenuItem key={p.name} value={p.name}>
                      {p.name}
                    </MenuItem>
                  ))}
                </Select>
                <FormHelperText>{t('ai.providerHelp')}</FormHelperText>
              </FormControl>

              <TextField
                label={t('ai.chatModel')}
                value={aiChatModel}
                onChange={(e) => {
                  setAiChatModel(e.target.value);
                  setAiSaveSuccess(false);
                }}
                placeholder={selectedProviderDefault ?? ''}
                helperText={
                  selectedProviderDefault
                    ? `${t('ai.defaultModel', { model: selectedProviderDefault })}. ${t('ai.chatModelHelp')}`
                    : t('ai.chatModelHelp')
                }
                sx={{ maxWidth: 400 }}
              />

              {aiSaveSuccess && (
                <Alert severity="success" onClose={() => setAiSaveSuccess(false)}>
                  {t('ai.saveSuccess')}
                </Alert>
              )}

              {aiSaveError && (
                <Alert severity="error" onClose={() => setAiSaveError(null)}>
                  {aiSaveError}
                </Alert>
              )}

              <Box sx={{ display: 'flex', gap: 2 }}>
                <Button
                  variant="contained"
                  onClick={handleAiSave}
                  disabled={aiSettingsMutation.isPending}
                  startIcon={aiSettingsMutation.isPending ? <CircularProgress size={16} /> : undefined}
                >
                  {t('ai.save')}
                </Button>
                <Button
                  variant="outlined"
                  onClick={handleAiReset}
                  disabled={aiSettingsMutation.isPending}
                >
                  {t('ai.resetToDefault')}
                </Button>
              </Box>

              <Divider sx={{ my: 2 }} />

              {/* BYOK Section */}
              <Typography variant="h6">{t('ai.byok.title')}</Typography>
              <Typography variant="body2" color="text.secondary">
                {t('ai.byok.description')}
              </Typography>

              {byokConfig?.lastTestStatus === 'FAILED' && (
                <Alert severity="warning" data-testid="byok-failed-banner">
                  {t('ai.byok.lastTestFailedBanner')}
                </Alert>
              )}

              {isByokLoading ? (
                <CircularProgress size={20} />
              ) : (
                <FormControl>
                  <RadioGroup
                    value={byokMode}
                    onChange={(e) => setByokMode(e.target.value as ByokMode)}
                  >
                    <FormControlLabel
                      value="platform"
                      control={<Radio data-testid="byok-radio-platform" />}
                      label={t('ai.byok.usePlatform')}
                    />
                    <FormControlLabel
                      value="own"
                      control={<Radio data-testid="byok-radio-own" />}
                      label={t('ai.byok.useOwn')}
                    />
                  </RadioGroup>
                </FormControl>
              )}

              {byokMode === 'own' && (
                <Box sx={{ display: 'flex', flexDirection: 'column', gap: 2, pl: 2 }}>
                  <FormControl sx={{ maxWidth: 400 }}>
                    <InputLabel>{t('ai.byok.provider')}</InputLabel>
                    <Select
                      value={byokProvider}
                      label={t('ai.byok.provider')}
                      onChange={(e) => {
                        const p = e.target.value as ByokProvider;
                        setByokProvider(p);
                        const def = BYOK_PROVIDERS.find((x) => x.value === p)?.defaultModel ?? '';
                        if (!byokModel) setByokModel(def);
                        setByokTestResult(null);
                      }}
                      data-testid="byok-provider-select"
                      inputProps={{ 'data-testid': 'byok-provider-select-input' }}
                    >
                      {BYOK_PROVIDERS.map((p) => (
                        <MenuItem key={p.value} value={p.value}>
                          {p.label}
                        </MenuItem>
                      ))}
                    </Select>
                  </FormControl>

                  <TextField
                    label={t('ai.byok.model')}
                    value={byokModel}
                    onChange={(e) => setByokModel(e.target.value)}
                    placeholder={selectedByokDefault ?? ''}
                    sx={{ maxWidth: 400 }}
                    inputProps={{ 'data-testid': 'byok-model-input' }}
                  />

                  {byokProvider === 'custom-openai' && (
                    <TextField
                      label={t('ai.byok.customUrl')}
                      value={byokBaseUrl}
                      onChange={(e) => setByokBaseUrl(e.target.value)}
                      placeholder={t('ai.byok.customUrlPlaceholder')}
                      sx={{ maxWidth: 400 }}
                      inputProps={{ 'data-testid': 'byok-base-url-input' }}
                    />
                  )}

                  <TextField
                    label={t('ai.byok.apiKey')}
                    type="password"
                    value={byokApiKey}
                    onChange={(e) => setByokApiKey(e.target.value)}
                    placeholder={
                      byokConfig?.hasApiKey
                        ? t('ai.byok.apiKeyStored')
                        : t('ai.byok.apiKeyPlaceholder')
                    }
                    sx={{ maxWidth: 400 }}
                    autoComplete="off"
                    inputProps={{ 'data-testid': 'byok-api-key-input' }}
                  />

                  {byokTestResult && (
                    <Alert
                      severity={byokTestResult.ok ? 'success' : 'error'}
                      data-testid="byok-test-result"
                      onClose={() => setByokTestResult(null)}
                    >
                      {byokTestResult.message}
                    </Alert>
                  )}

                  {byokSaveSuccess && (
                    <Alert severity="success" onClose={() => setBYokSaveSuccess(false)}>
                      {t('ai.byok.saved')}
                    </Alert>
                  )}

                  {byokSaveError && (
                    <Alert severity="error" onClose={() => setByokSaveError(null)}>
                      {byokSaveError}
                    </Alert>
                  )}

                  <Box sx={{ display: 'flex', gap: 2, flexWrap: 'wrap' }}>
                    <Button
                      variant="outlined"
                      onClick={handleByokTest}
                      disabled={byokTestMutation.isPending || !byokApiKey || !byokModel}
                      data-testid="byok-test-button"
                    >
                      {t('ai.byok.testConnection')}
                    </Button>
                    <Button
                      variant="contained"
                      onClick={handleByokSave}
                      disabled={byokSaveMutation.isPending || !byokModel || (!byokConfig?.hasApiKey && !byokApiKey)}
                      data-testid="byok-save-button"
                    >
                      {t('ai.byok.save')}
                    </Button>
                    <Button
                      variant="text"
                      color="warning"
                      onClick={handleByokReset}
                      disabled={byokDeleteMutation.isPending || !byokConfig}
                      data-testid="byok-reset-button"
                    >
                      {t('ai.byok.reset')}
                    </Button>
                  </Box>
                </Box>
              )}
            </Box>
          )}
        </Paper>
      )}

      <Dialog open={deleteDialogOpen} onClose={handleCloseDeleteDialog} maxWidth="sm" fullWidth>
        <DialogTitle color="error">
          {t('dangerZone.confirmTitle')}
        </DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 3 }}>
            {t('dangerZone.confirmDescription')}
          </Typography>
          <Typography variant="body2" fontWeight="bold" sx={{ mb: 1 }}>
            {t('dangerZone.confirmInstruction')}
          </Typography>
          <TextField
            fullWidth
            value={confirmText}
            onChange={(e) => setConfirmText(e.target.value)}
            placeholder={t('dangerZone.confirmPlaceholder')}
            autoComplete="off"
          />
          {deleteError && (
            <Alert severity="error" sx={{ mt: 2 }}>
              {deleteError}
            </Alert>
          )}
        </DialogContent>
        <DialogActions>
          <Button onClick={handleCloseDeleteDialog} disabled={deleteAccountMutation.isPending}>
            {t('dangerZone.cancelButton')}
          </Button>
          <Button
            variant="contained"
            color="error"
            onClick={handleDeleteConfirm}
            disabled={deleteAccountMutation.isPending || confirmText !== 'DELETE MY ACCOUNT'}
            startIcon={deleteAccountMutation.isPending ? <CircularProgress size={16} /> : <DeleteForeverIcon />}
          >
            {deleteAccountMutation.isPending ? t('dangerZone.deleting') : t('dangerZone.confirmButton')}
          </Button>
        </DialogActions>
      </Dialog>
    </Container>
  );
};
