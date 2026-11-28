import apiClient from './client';

export interface RegisterRequest {
  email: string;
  password: string;
  tenantName: string;
  /**
   * 2026-05-06 PM feedback #5 — Brazilian CPF (11 digits, anti-fake-account
   * guard for candidate registration). Frontend strips formatting before
   * submission; backend re-strips and persists digits-only.
   */
  cpf: string;
  /** Cloudflare Turnstile token; PM feedback 2026-05-06 #6. Optional in dev. */
  turnstileToken?: string;
  /** Spec 039 — explicit Terms of Use + Privacy Policy acceptance. Must be true. */
  termsAccepted: boolean;
  /** Spec 039 — locale recorded on the consent audit row ("en" | "pt-BR" | "es"). */
  locale?: string;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface AuthResponse {
  token: string;
  email: string;
  tenantId: number;
  role: string;
}

export interface UserInfoResponse {
  id: number;
  email: string;
  tenantId: number;
  role: string;
  createdAt: string;
  /** Wave 26 (spec 018): true if a local password is set. */
  hasPassword: boolean;
  /**
   * 2026-05-06 PM feedback #5 (gap A) — true when the candidate must
   * back-fill a CPF before the rest of the SPA unlocks (Google OAuth
   * signups, legacy pre-CPF rows). False for COMPANY_ADMIN and for
   * candidates who already have a CPF on file.
   */
  cpfRequired: boolean;
  /**
   * 2026-05-07 bug fix — formatted CPF ("123.456.789-00") for the
   * authenticated user, or {@code null} when no CPF is on file. The
   * Profile editor reads its CPF status from this field so it stays
   * correct even when no Profile row has been created yet.
   */
  cpf?: string | null;
}

export interface CompleteProfileRequest {
  /** 11 digits (formatted or raw — frontend strips before POST). */
  cpf: string;
}

export const register = async (data: RegisterRequest): Promise<AuthResponse> => {
  const response = await apiClient.post<AuthResponse>('/auth/register', data);
  localStorage.setItem('token', response.data.token);
  return response.data;
};

export const login = async (data: LoginRequest): Promise<AuthResponse> => {
  const response = await apiClient.post<AuthResponse>('/auth/login', data);
  localStorage.setItem('token', response.data.token);
  return response.data;
};

export interface ClaimRequest {
  token: string;
  password: string;
  /** Spec 041 — the claiming professional accepts Terms/Privacy. Must be true. */
  termsAccepted: boolean;
  locale?: string;
}

/** Spec 041 — claim a partner-provisioned account (set password + accept terms). */
export const claim = async (data: ClaimRequest): Promise<AuthResponse> => {
  const response = await apiClient.post<AuthResponse>('/auth/claim', data);
  localStorage.setItem('token', response.data.token);
  return response.data;
};

export const getCurrentUser = async (): Promise<UserInfoResponse> => {
  const response = await apiClient.get<UserInfoResponse>('/auth/me');
  return response.data;
};

/**
 * 2026-05-06 PM feedback #5 (gap A) — POST to back-fill the candidate's
 * CPF after a Google-only signup. Returns the refreshed UserInfoResponse
 * so the caller can refetch the route guard's source of truth.
 */
export const completeProfile = async (
  data: CompleteProfileRequest
): Promise<UserInfoResponse> => {
  const response = await apiClient.post<UserInfoResponse>('/v1/account/complete-profile', data);
  return response.data;
};

export const logout = () => {
  localStorage.removeItem('token');
  // 2026-05-06 — clear ephemeral per-tab UI state (jobs list filters,
  // branding preview snapshot) so the next user starts clean.
  try {
    sessionStorage.removeItem('jobs-list-filters');
  } catch {
    // sessionStorage unavailable — nothing to clear.
  }
  window.location.href = `${import.meta.env.BASE_URL}login`;
};
