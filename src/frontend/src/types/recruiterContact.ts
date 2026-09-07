export type RecruiterContactType = 'CALL_INVITE' | 'MESSAGE';

export interface RecruiterContactRequest {
  contactType: RecruiterContactType;
  subject: string;
  body: string;
  videoLink?: string;
  proposedTimes?: string[];
}

export interface RecruiterContactResponse {
  success: boolean;
  notificationId: number | null;
  emailDelivered: boolean;
  message: string;
}
