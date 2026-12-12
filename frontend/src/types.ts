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
  micr?: string | null;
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

// ---- admin, import and export (see the controllers in admin, profile, ingest and export) ----

export interface UserView {
  id: number;
  username: string;
  displayName: string | null;
  role: 'ADMIN' | 'REVIEWER';
  enabled: boolean;
  createdAt: string;
}

export interface PluginView {
  id: string;
  name: string;
  version: string;
  source: 'BUILTIN' | 'JAR';
  fileTypes: string[];
  enabled: boolean;
  loadError: string | null;
  toggleable: boolean;
}

export type ProfileKind = 'CUSTOMERS' | 'INVOICES' | 'BANK_STATEMENT';
export type ProfileFormat = 'CSV' | 'XLS' | 'XLSX';

export interface InputProfileBody {
  name: string;
  kind: ProfileKind;
  format: ProfileFormat;
  delimiter: string | null;
  hasHeader: boolean;
  dateFormat: string;
  columnMap: Record<string, string>;
  version?: number;
}

export interface InputProfile extends InputProfileBody {
  id: number;
  version: number;
}

export interface OutputColumn {
  field: string;
  label: string;
}

export interface OutputProfileBody {
  name: string;
  format: ProfileFormat;
  delimiter: string | null;
  header: boolean;
  dateFormat: string;
  encoding: string;
  utf8Bom: boolean;
  decimalSeparator: string;
  columns: OutputColumn[];
  version?: number;
}

export interface OutputProfile extends OutputProfileBody {
  id: number;
  version: number;
}

export type ImportStatus = 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED' | 'DUPLICATE';

export interface ImportFile {
  id: number;
  originalName: string;
  sha256: string | null;
  kind: string | null;
  status: ImportStatus;
  message: string | null;
  createdAt: string | null;
  finishedAt: string | null;
  rowsImported: number | null;
  rowsSkipped: number | null;
  inputProfileId: number | null;
  duplicateOf: number | null;
  source: string | null;
}

export interface ImportPage {
  content: ImportFile[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ExportSummary {
  batchId: number | null;
  fileName: string | null;
  rows: number;
  payments: number;
  message: string | null;
}

export interface ProfileItem {
  id: number;
  name: string;
  format: ProfileFormat;
}

export interface BatchItem {
  id: number;
  profileName: string;
  fileName: string;
  rows: number;
  payments: number;
  createdAt: string;
  createdBy: string;
  reExport: boolean;
  published: boolean;
  sourceBatchId?: number | null;
}

export interface BatchPage {
  content: BatchItem[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ReadyCount {
  approvedPayments: number;
  approvedAllocations: number;
}

// ---- Match history and audit (see AuditController)

export type MatchEventName = 'PROPOSED' | 'LINKED' | 'UNLINKED' | 'APPROVED' | 'REOPENED' | 'UNMATCHED' | 'EXPIRED' | 'EXPORTED';

export interface MatchHistoryRow {
  id: number;
  proposalId: number | null;
  event: MatchEventName;
  matchCase: MatchCase | null;
  confidence: number | null;
  difference: number | null;
  totalPayment: number | null;
  totalAllocated: number | null;
  currency: string | null;
  actor: string;
  source: string;
  occurredAt: string;
  paymentIds: number[];
  invoiceIds: number[];
}

export interface HistoryPage {
  content: MatchHistoryRow[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export type AuditSeverityName = 'INFO' | 'WARNING' | 'CRITICAL';
export type FindingSource = 'DETERMINISTIC' | 'AI';
export type FindingStatusName = 'OPEN' | 'ACKNOWLEDGED' | 'DISMISSED';

export interface AuditFinding {
  id: number;
  runId: number;
  source: FindingSource;
  ruleCode: string;
  severity: AuditSeverityName;
  historyId: number | null;
  proposalId: number | null;
  paymentId: number | null;
  invoiceId: number | null;
  title: string;
  detail: string;
  evidence: Record<string, unknown> | null;
  status: FindingStatusName;
  timesSeen: number;
  createdAt: string;
  lastSeenAt: string;
  resolvedBy: string | null;
  resolvedAt: string | null;
  resolutionNote: string | null;
}

export interface FindingPage {
  content: AuditFinding[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface AuditRun {
  id: number;
  triggerType: string;
  requestedBy: string;
  startedAt: string;
  finishedAt: string | null;
  recordsScanned: number;
  deterministicFindings: number;
  aiFindings: number;
  aiStatus: string;
  aiModel: string | null;
  aiMessage: string | null;
}

export interface AuditRunPage {
  content: AuditRun[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface AuditRunResult {
  run: AuditRun;
  findings: AuditFinding[];
}

export interface RuleInfo {
  code: string;
  title: string;
}
