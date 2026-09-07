import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Career Profile Editor — wraps tab navigation + the Experience/Education
 * list CTAs + their inline forms. Pairs with ProfilePage (which holds the
 * Profile Information form fields + CPF surface). Spec 060 / Wave 39 — the
 * profile-editor E2E suite uses this POM as its action surface.
 *
 * Keep this POM thin: it does not duplicate ProfilePage selectors. Tests
 * compose both POMs against the same `Page` instance.
 */
export class ProfileEditorPage {
  readonly page: Page;
  readonly pageHeading: Locator;

  // Experience tab actions — i18n-tolerant via regex match on the
  // English/Portuguese add-button copy from profile.json.
  readonly addExperienceButton: Locator;
  readonly experienceCompanyInput: Locator;
  readonly experienceRoleInput: Locator;
  readonly experienceLocationInput: Locator;
  readonly experienceStartDateInput: Locator;
  readonly experienceEndDateInput: Locator;
  readonly experienceResponsibilitiesInput: Locator;
  readonly experienceSaveButton: Locator;

  // Education tab actions
  readonly addEducationButton: Locator;
  readonly educationInstitutionInput: Locator;
  readonly educationDegreeInput: Locator;
  readonly educationFieldOfStudyInput: Locator;
  readonly educationStartDateInput: Locator;
  readonly educationEndDateInput: Locator;
  readonly educationSaveButton: Locator;

  // Locale switcher (header globe button shows current short code).
  readonly localeButtonEN: Locator;
  readonly localeButtonPT: Locator;

  constructor(page: Page) {
    this.page = page;
    this.pageHeading = page
      .getByRole('heading', { name: /Career Profile Editor|Editor de Perfil/i })
      .first();

    this.addExperienceButton = page.getByRole('button', {
      name: /Add Job Experience|Adicionar Experiencia/i,
    });
    this.experienceCompanyInput = page.getByLabel(/^Company|^Empresa/);
    this.experienceRoleInput = page.getByLabel(/^Role|^Cargo|Funcao/);
    this.experienceLocationInput = page.getByLabel(/^Location|^Localizacao/);
    this.experienceStartDateInput = page.getByLabel(/^Start Date|Data de Inicio/);
    this.experienceEndDateInput = page.getByLabel(/^End Date|Data de Termino/);
    this.experienceResponsibilitiesInput = page.getByLabel(/Responsibilities|Responsabilidades/);
    this.experienceSaveButton = page
      .getByRole('button', { name: /Add Experience|Save Experience|Adicionar|Salvar/i })
      .last();

    this.addEducationButton = page.getByRole('button', {
      name: /Add Education|Adicionar Formacao|Adicionar Educacao/i,
    });
    this.educationInstitutionInput = page.getByLabel(/Institution|Instituicao/);
    this.educationDegreeInput = page.getByLabel(/^Degree|Diploma|Titulacao/);
    this.educationFieldOfStudyInput = page.getByLabel(/Field of Study|Area de Estudo/);
    this.educationStartDateInput = page.getByLabel(/^Start Date|Data de Inicio/);
    this.educationEndDateInput = page.getByLabel(/^End Date|Data de Termino/);
    this.educationSaveButton = page
      .getByRole('button', { name: /Add Education|Save Education|Adicionar|Salvar/i })
      .last();

    this.localeButtonEN = page.locator('button').filter({ hasText: /^EN$/ }).first();
    this.localeButtonPT = page.locator('button').filter({ hasText: /^PT$/ }).first();
  }

  async goto(): Promise<void> {
    await this.page.goto('profile');
    await this.page.waitForLoadState('domcontentloaded');
  }

  async expectLoaded(): Promise<void> {
    await expect(this.pageHeading).toBeVisible({ timeout: 10_000 });
  }

  async fillExperience(data: {
    company: string;
    role: string;
    startDate: string;
    endDate?: string;
    location?: string;
    responsibilities?: string;
  }): Promise<void> {
    await this.experienceRoleInput.fill(data.role);
    await this.experienceCompanyInput.fill(data.company);
    if (data.location) await this.experienceLocationInput.fill(data.location);
    await this.experienceStartDateInput.fill(data.startDate);
    if (data.endDate) await this.experienceEndDateInput.fill(data.endDate);
    if (data.responsibilities) {
      await this.experienceResponsibilitiesInput.fill(data.responsibilities);
    }
  }

  async fillEducation(data: {
    institution: string;
    degree: string;
    fieldOfStudy?: string;
    startDate: string;
    endDate: string;
  }): Promise<void> {
    await this.educationInstitutionInput.fill(data.institution);
    await this.educationDegreeInput.fill(data.degree);
    if (data.fieldOfStudy) await this.educationFieldOfStudyInput.fill(data.fieldOfStudy);
    await this.educationStartDateInput.fill(data.startDate);
    await this.educationEndDateInput.fill(data.endDate);
  }

  /**
   * Toggle the locale via the header globe-button menu. Defaults to PT
   * when called from EN, and to EN when called from PT — caller passes
   * the target locale explicitly to keep the assertion deterministic.
   */
  async switchLocale(target: 'en' | 'pt-BR'): Promise<void> {
    const opener = target === 'pt-BR' ? this.localeButtonEN : this.localeButtonPT;
    if (await opener.isVisible().catch(() => false)) {
      await opener.click();
    }
    const optionLabel = target === 'pt-BR' ? /Portugues|Português/i : /English/i;
    await this.page.getByText(optionLabel).first().click();
    // i18n re-render is fast but not instantaneous. Wait one tick.
    await this.page.waitForTimeout(300);
  }
}
