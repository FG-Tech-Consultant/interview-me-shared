import { type Locator, type Page, expect } from '@playwright/test';

/**
 * Page Object for the JobFitChatWidget — the floating chat that opens on a
 * public job page (/jobs/{companySlug}/{jobSlug}). No visitor identification
 * gate; an anonymous browser context can interview the vacancy and then
 * trade up via the "Leave my contact" CTA, which mounts LeaveContactDialog.
 *
 * Mirrors data-testid attributes from
 *   src/frontend/src/components/public-job/JobFitChatWidget.tsx
 *   src/frontend/src/components/public-job/JobFitCTA.tsx
 *   src/frontend/src/components/public-job/LeaveContactDialog.tsx
 */
export class VisitorChatWidget {
  readonly page: Page;

  // CTA on the public-job page that opens the widget.
  readonly openCtaButton: Locator;
  readonly openCtaCard: Locator;

  // Widget surface
  readonly widget: Locator;
  readonly defaultHeader: Locator;
  readonly namedHeader: Locator;
  readonly closeButton: Locator;
  readonly minimizeButton: Locator;
  readonly minimizedBar: Locator;
  readonly minimizedRestoreButton: Locator;
  readonly messages: Locator;
  readonly quickPromptsRow: Locator;
  readonly quickRolePrompt: Locator;
  readonly quickCompanyPrompt: Locator;
  readonly quickFitPrompt: Locator;
  readonly input: Locator;
  readonly sendButton: Locator;
  readonly leaveContactButton: Locator;

  // LeaveContactDialog surface
  readonly leaveContactDialog: Locator;
  readonly leaveContactName: Locator;
  readonly leaveContactEmail: Locator;
  readonly leaveContactSubmit: Locator;
  readonly leaveContactFeedback: Locator;
  readonly leaveContactShareCheckbox: Locator;
  readonly leaveContactConsent: Locator;
  readonly leaveContactFitPreview: Locator;

  constructor(page: Page) {
    this.page = page;
    this.openCtaButton = page.getByTestId('job-fit-cta-button');
    this.openCtaCard = page.getByTestId('job-fit-cta-card');

    this.widget = page.getByTestId('job-fit-chat-widget');
    this.defaultHeader = page.getByTestId('job-fit-chat-widget-default-header');
    this.namedHeader = page.getByTestId('job-fit-chat-widget-named-header');
    this.closeButton = page.getByTestId('chat-widget-close');
    this.minimizeButton = page.getByTestId('chat-widget-minimize');
    this.minimizedBar = page.getByTestId('job-fit-chat-widget-minimized-bar');
    this.minimizedRestoreButton = page.getByTestId('chat-widget-restore');
    this.messages = page.getByTestId('job-fit-chat-messages');
    this.quickPromptsRow = page.getByTestId('job-fit-chat-quick-prompts');
    this.quickRolePrompt = page.getByTestId('job-fit-chat-quick-role');
    this.quickCompanyPrompt = page.getByTestId('job-fit-chat-quick-company');
    this.quickFitPrompt = page.getByTestId('job-fit-chat-quick-fit');
    this.input = page.getByTestId('job-fit-chat-input');
    this.sendButton = page.getByTestId('job-fit-chat-send');
    this.leaveContactButton = page.getByTestId('job-fit-leave-contact-button');

    this.leaveContactDialog = page.getByTestId('leave-contact-dialog');
    this.leaveContactName = page.getByTestId('leave-contact-name');
    this.leaveContactEmail = page.getByTestId('leave-contact-email');
    this.leaveContactSubmit = page.getByTestId('leave-contact-submit');
    this.leaveContactFeedback = page.getByTestId('leave-contact-feedback');
    this.leaveContactShareCheckbox = page.getByTestId('leave-contact-share-conversation');
    this.leaveContactConsent = page.getByTestId('leave-contact-consent-checkbox');
    this.leaveContactFitPreview = page.getByTestId('leave-contact-fit-preview');
  }

  /** Click the gradient CTA on the public job page to mount the widget. */
  async open(): Promise<void> {
    // The gradient card is itself clickable; the inline Button is the typical
    // accessibility-first surface. Both fire the same handler.
    await this.openCtaButton.first().scrollIntoViewIfNeeded();
    await this.openCtaButton.first().click();
    await expect(this.widget).toBeVisible({ timeout: 10_000 });
  }

  /** Type a message into the input and send via the Send button. */
  async sendMessage(text: string, sendTimeout = 120_000): Promise<void> {
    await this.input.fill(text);
    await this.sendButton.click();
    // Wait for the assistant to reply or the loading indicator to clear.
    await this.page.waitForFunction(
      () => {
        const sel = document.querySelector('[data-testid="job-fit-chat-send"]') as HTMLButtonElement | null;
        return !!sel && !sel.disabled;
      },
      undefined,
      { timeout: sendTimeout }
    );
  }

  /** Returns the count of message stacks rendered (user + assistant). */
  async messageCount(): Promise<number> {
    return this.messages.locator('> .MuiStack-root').count();
  }

  /**
   * Open the LeaveContactDialog by clicking the "Leave my contact" CTA at the
   * bottom of the widget body.
   */
  async openLeaveContact(): Promise<void> {
    await this.leaveContactButton.click();
    await expect(this.leaveContactDialog).toBeVisible({ timeout: 5_000 });
  }

  /**
   * Submit the LeaveContactDialog with the provided minimal payload.
   * Required: name + email. Optional: phone, linkedin, otherLinks, notes,
   * shareConversation (default true on the form). Other fields are filled
   * by label since they don't have data-testids.
   */
  async submitLeaveContact(payload: {
    name: string;
    email: string;
    phone?: string;
    linkedin?: string;
    otherLinks?: string;
    notes?: string;
    shareConversation?: boolean;
  }): Promise<void> {
    await this.leaveContactName.fill(payload.name);
    await this.leaveContactEmail.fill(payload.email);
    if (payload.phone != null) {
      await this.page.getByLabel(/phone/i).fill(payload.phone);
    }
    if (payload.linkedin != null) {
      await this.page.getByLabel(/linkedin/i).first().fill(payload.linkedin);
    }
    if (payload.otherLinks != null) {
      await this.page.getByLabel(/other links/i).fill(payload.otherLinks);
    }
    if (payload.notes != null) {
      await this.page.getByLabel(/notes/i).fill(payload.notes);
    }
    if (payload.shareConversation === false) {
      await this.leaveContactShareCheckbox.uncheck();
    }
    // The consent checkbox is required to enable the submit button.
    await this.leaveContactConsent.check();
    await this.leaveContactSubmit.click();
  }

  async expectFeedbackSuccess(): Promise<void> {
    const feedback = this.leaveContactFeedback;
    await expect(feedback).toBeVisible({ timeout: 10_000 });
    // MUI Alert with severity=success exposes role=alert + class match.
    await expect(feedback).toHaveAttribute('role', 'alert');
  }

  async expectWidgetClosed(): Promise<void> {
    await expect(this.widget).toHaveCount(0, { timeout: 10_000 });
  }
}
