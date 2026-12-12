import type {
  ApproveRequest, AuditFinding, AuditRunPage, AuditRunResult, EditRequest, BatchPage, ExportSummary, FindingPage,
  HistoryPage, ImportFile, ImportPage, InputProfile, InputProfileBody, LinkRequest, OutputProfile, OutputProfileBody,
  PaymentDetail, PluginView, ProfileItem, QueuePage, ReadyCount, RuleInfo, Status, User, UserView,
} from './types';

/** An error answer from the server. The message is the server's own `error` text. */
export class ApiError extends Error {
  constructor(
    public readonly status: number,
    message: string,
    public readonly code?: string,
    /** Field level errors the server sent with a 400 (field name to message). */
    public readonly errors?: Record<string, string>,
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

let unauthorizedHandler: (() => void) | null = null;

/** Called when any call other than login gets a 401 (the session ended). */
export function setUnauthorizedHandler(handler: (() => void) | null): void {
  unauthorizedHandler = handler;
}

interface Options {
  body?: unknown;
  /** A multipart body. The browser sets the content type and boundary itself. */
  form?: FormData;
  /** A 401 on login means bad credentials, not an ended session. */
  skipUnauthorizedHandler?: boolean;
}

async function request<T>(method: string, path: string, options: Options = {}): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (method !== 'GET') headers['X-Requested-With'] = 'XMLHttpRequest';
  let body: string | undefined;
  if (options.form) {
    body = options.form as unknown as string;
  } else if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json';
    body = JSON.stringify(options.body);
  }
  let res: Response;
  try {
    res = await fetch(path, { method, headers, body, credentials: 'same-origin' });
  } catch {
    throw new ApiError(0, 'could not reach the server');
  }
  const text = await res.text();
  let json: unknown;
  if (text) {
    try {
      json = JSON.parse(text);
    } catch {
      json = undefined;
    }
  }
  if (!res.ok) {
    if (res.status === 401 && !options.skipUnauthorizedHandler) unauthorizedHandler?.();
    const err = (json ?? {}) as { error?: string; message?: string; code?: string; errors?: Record<string, string> };
    const fields = err.errors && typeof err.errors === 'object' ? err.errors : undefined;
    const fallback = fields ? 'validation failed' : `request failed (${res.status})`;
    throw new ApiError(res.status, err.error ?? err.message ?? fallback, err.code, fields);
  }
  return json as T;
}

/** Turns a Content-Disposition header into a safe file name: no path, no odd characters, never empty. */
export function safeFileName(header: string | null, fallback: string): string {
  let name = '';
  const star = /filename\*\s*=\s*[^']*'[^']*'([^;]+)/i.exec(header ?? '');
  const plain = /filename\s*=\s*"?([^";]+)"?/i.exec(header ?? '');
  const raw = star?.[1] ?? plain?.[1] ?? '';
  try {
    name = star ? decodeURIComponent(raw) : raw;
  } catch {
    name = raw;
  }
  name = name.split(/[\\/]/).pop() ?? '';
  name = name.replace(/[^A-Za-z0-9._-]+/g, '_').replace(/^[._]+/, '').slice(0, 100);
  return name || fallback;
}

/** GET a file with the session cookie. Errors come back as ApiError like every other call (a 401 ends the session). */
async function download(path: string, fallbackName: string): Promise<{ blob: Blob; fileName: string }> {
  let res: Response;
  try {
    res = await fetch(path, { method: 'GET', credentials: 'same-origin' });
  } catch {
    throw new ApiError(0, 'could not reach the server');
  }
  if (!res.ok) {
    if (res.status === 401) unauthorizedHandler?.();
    let err: { error?: string; code?: string } = {};
    try {
      err = JSON.parse(await res.text()) as typeof err;
    } catch {
      err = {};
    }
    throw new ApiError(res.status, err.error ?? `download failed (${res.status})`, err.code);
  }
  return { blob: await res.blob(), fileName: safeFileName(res.headers.get('Content-Disposition'), fallbackName) };
}

/** Saves a downloaded file through a temporary object URL, which is revoked a moment later (some browsers start the download after the click returns). */
export function saveBlob(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob);
  try {
    const a = document.createElement('a');
    a.href = url;
    a.download = fileName;
    document.body.appendChild(a);
    a.click();
    a.remove();
  } finally {
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }
}

const payment = (id: number) => `/api/review/payments/${id}`;

function queryString(params: Record<string, string | number | undefined>): string {
  const q = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== '') q.set(k, String(v));
  }
  const s = q.toString();
  return s ? `?${s}` : '';
}

export const api = {
  login: (username: string, password: string) =>
    request<User>('POST', '/api/login', { body: { username, password }, skipUnauthorizedHandler: true }),
  logout: () => request<unknown>('POST', '/api/logout'),
  me: () => request<User>('GET', '/api/me', { skipUnauthorizedHandler: true }),
  queue: (status: Status, page = 0, size = 20) =>
    request<QueuePage>('GET', `/api/review/queue?status=${encodeURIComponent(status)}&page=${page}&size=${size}`),
  detail: (id: number) => request<PaymentDetail>('GET', payment(id)),
  save: (id: number, edit: EditRequest) => request<PaymentDetail>('PUT', payment(id), { body: edit }),
  link: (id: number, link: LinkRequest) => request<PaymentDetail>('POST', `${payment(id)}/links`, { body: link }),
  unlink: (id: number, invoiceId: number, version: number) =>
    request<PaymentDetail>('DELETE', `${payment(id)}/links/${invoiceId}?version=${version}`),
  approve: (id: number, approve: ApproveRequest) =>
    request<PaymentDetail>('POST', `${payment(id)}/approve`, { body: approve }),
  reopen: (id: number, version: number) => request<PaymentDetail>('POST', `${payment(id)}/reopen`, { body: { version } }),
  unmatched: (id: number, version: number, reason: string) =>
    request<PaymentDetail>('POST', `${payment(id)}/unmatched`, { body: reason ? { version, reason } : { version } }),

  // admin: settings
  settings: () => request<Record<string, string>>('GET', '/api/admin/settings'),
  saveSettings: (changes: Record<string, string>) => request<Record<string, string>>('PUT', '/api/admin/settings', { body: changes }),
  // admin: users
  users: () => request<UserView[]>('GET', '/api/admin/users'),
  createUser: (b: { username: string; password: string; role: string; displayName?: string }) =>
    request<UserView>('POST', '/api/admin/users', { body: b }),
  updateUser: (id: number, b: { role: string; enabled: boolean; displayName?: string | null }) =>
    request<UserView>('PUT', `/api/admin/users/${id}`, { body: b }),
  enableUser: (id: number) => request<UserView>('POST', `/api/admin/users/${id}/enable`),
  disableUser: (id: number) => request<UserView>('POST', `/api/admin/users/${id}/disable`),
  resetPassword: (id: number, password: string) => request<unknown>('PUT', `/api/admin/users/${id}/password`, { body: { password } }),
  deleteUser: (id: number) => request<unknown>('DELETE', `/api/admin/users/${id}`),
  // admin: plugins
  plugins: () => request<PluginView[]>('GET', '/api/admin/plugins'),
  setPluginEnabled: (id: string, enabled: boolean) =>
    request<PluginView>('PUT', `/api/admin/plugins/${encodeURIComponent(id)}/enabled`, { body: { enabled } }),
  // admin: profiles
  inputProfiles: () => request<InputProfile[]>('GET', '/api/admin/input-profiles'),
  createInputProfile: (b: InputProfileBody) => request<InputProfile>('POST', '/api/admin/input-profiles', { body: b }),
  updateInputProfile: (id: number, b: InputProfileBody) => request<InputProfile>('PUT', `/api/admin/input-profiles/${id}`, { body: b }),
  deleteInputProfile: (id: number) => request<unknown>('DELETE', `/api/admin/input-profiles/${id}`),
  importInputProfile: (file: File, rename: boolean) => {
    const form = new FormData();
    form.append('file', file);
    return request<InputProfile>('POST', `/api/admin/input-profiles/import${rename ? '?rename=true' : ''}`, { form });
  },
  outputProfiles: () => request<OutputProfile[]>('GET', '/api/admin/output-profiles'),
  createOutputProfile: (b: OutputProfileBody) => request<OutputProfile>('POST', '/api/admin/output-profiles', { body: b }),
  updateOutputProfile: (id: number, b: OutputProfileBody) => request<OutputProfile>('PUT', `/api/admin/output-profiles/${id}`, { body: b }),
  deleteOutputProfile: (id: number) => request<unknown>('DELETE', `/api/admin/output-profiles/${id}`),
  importOutputProfile: (file: File, rename: boolean) => {
    const form = new FormData();
    form.append('file', file);
    return request<OutputProfile>('POST', `/api/admin/output-profiles/import${rename ? '?rename=true' : ''}`, { form });
  },
  // imports
  uploadImport: (file: File, inputProfileId?: number, currency?: string) => {
    const form = new FormData();
    form.append('file', file);
    const q = new URLSearchParams();
    if (inputProfileId !== undefined) q.set('inputProfileId', String(inputProfileId));
    if (currency) q.set('currency', currency);
    const qs = q.toString();
    return request<ImportFile>('POST', `/api/imports${qs ? `?${qs}` : ''}`, { form });
  },
  imports: (page = 0, size = 20) => request<ImportPage>('GET', `/api/imports?page=${page}&size=${size}`),
  importStatus: (id: number) => request<ImportFile>('GET', `/api/imports/${id}`),
  downloadInputProfile: (id: number) => download(`/api/admin/input-profiles/${id}/export`, 'input-profile.json'),
  downloadOutputProfile: (id: number) => download(`/api/admin/output-profiles/${id}/export`, 'output-profile.json'),
  importProfiles: () => request<ProfileItem[]>('GET', '/api/imports/profiles'),
  // export
  exportProfiles: () => request<ProfileItem[]>('GET', '/api/export/profiles'),
  exportBatches: (page = 0, size = 20) => request<BatchPage>('GET', `/api/export/batches?page=${page}&size=${size}`),
  exportReady: () => request<ReadyCount>('GET', '/api/export/ready'),
  runExport: (outputProfileId: number) => request<ExportSummary>('POST', '/api/export', { body: { outputProfileId } }),
  reExport: (batchId: number, body: { outputProfileId?: number; force?: boolean }) =>
    request<ExportSummary>('POST', `/api/export/batches/${batchId}/re-export`, { body }),
  // audit and match history
  auditHistory: (f: { paymentId?: number; invoiceId?: number; proposalId?: number; event?: string; page?: number; size?: number } = {}) =>
    request<HistoryPage>('GET', `/api/audit/history${queryString(f)}`),
  auditFindings: (f: { status?: string; runId?: number; page?: number; size?: number } = {}) =>
    request<FindingPage>('GET', `/api/audit/findings${queryString(f)}`),
  auditRuns: (page = 0, size = 20) => request<AuditRunPage>('GET', `/api/audit/runs${queryString({ page, size })}`),
  auditRules: () => request<RuleInfo[]>('GET', '/api/audit/rules'),
  runAudit: (useAi?: boolean) =>
    request<AuditRunResult>('POST', '/api/audit/runs', { body: useAi === undefined ? {} : { useAi } }),
  acknowledgeFinding: (id: number, note?: string) =>
    request<AuditFinding>('POST', `/api/audit/findings/${id}/acknowledge`, { body: note ? { note } : {} }),
  dismissFinding: (id: number, note?: string) =>
    request<AuditFinding>('POST', `/api/audit/findings/${id}/dismiss`, { body: note ? { note } : {} }),
};
