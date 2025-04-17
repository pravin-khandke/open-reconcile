// Shapes of the review API (see ReviewController and its records). Money arrives as JSON numbers
// and is only ever turned into exact minor units (see money.ts) before any comparison.

export type Status = 'NEW' | 'PROPOSED' | 'UNMATCHED' | 'APPROVED' | 'EXPORTED';
export const STATUSES: Status[] = ['NEW', 'PROPOSED', 'UNMATCHED', 'APPROVED', 'EXPORTED'];

export type MatchCase = 'EXACT' | 'OVERPAYMENT' | 'UNDERPAYMENT' | 'SPLIT' | 'MULTI_PAYMENT' | 'UNMATCHED';

export interface User {
  username: string;
  role: string;
}

export interface QueueRow {
  id: number;
  payer: string | null;
  amount: number | null;
  currency: string | null;
  date: string | null;
  status: Status;
  needsManualEntry: boolean;
  lowConfidenceCount: number;
  matchCase: MatchCase | null;
  confidence: number | null;
}

export interface QueuePage {
  content: QueueRow[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface Allocation {
  paymentId: number;
  invoiceId: number;
  invoiceNumber: string;
  customerId: number;
  customerName: string;
  currency: string;
  invoiceAmount: number;
  invoiceRemaining: number;
  amount: number;
  status: string;
}

export interface Proposal {
  id: number;
  matchCase: MatchCase;
  difference: number | null;
  confidence: number | null;
  warning: boolean;
  contested: boolean;
  edited: boolean;
  confirmed: boolean;
  evidence: string[];
  paymentIds: number[];
  allocations: Allocation[];
  allocatedTotal: number;
}

export interface PaymentDetail {
  id: number;
  version: number;
  source: string;
  status: Status;
  direction: string;
  amount: number | null;
  currency: string | null;
  date: string | null;
  payer: string | null;
  chequeNo: string | null;
  utr: string | null;
  reference: string | null;
  narration: string | null;
  proposable: boolean;
  needsManualEntry: boolean;
  returnEntry: boolean;
  sourcePage: number | null;
  imageUrl: string | null;
  lowConfidenceFields: string[];
  manuallyCorrectedFields: string[];
  confidence: Record<string, number>;
  proposal: Proposal | null;
  warnings: string[];
  approvedBy: string | null;
  approvedAt: string | null;
  unmatchedByDecision: boolean;
  unmatchedReason: string | null;
}

export interface EditRequest {
  version: number;
  payer?: string;
  amount?: string;
  currency?: string;
  date?: string;
  chequeNo?: string;
  utr?: string;
  reference?: string;
  narration?: string;
  direction?: string;
}

export interface LinkRequest {
  version: number;
  invoiceId: number;
  amount: string;
}

export interface ApproveRequest {
  version: number;
  confirmOverpayment: boolean;
  confirmUnderpayment: boolean;
  acknowledgeLowConfidence: boolean;
}
