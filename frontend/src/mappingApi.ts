export interface SaveMappingRequest {
  customerId: number;
  saveMicr: boolean;
  saveAlias: boolean;
}

export interface SavedMapping {
  id: number;
  kind: 'ALIAS' | 'MICR';
  value: string;
  key: string;
}

export interface SaveMappingResponse {
  paymentId: number;
  customerId: number;
  customerName: string;
  mappings: SavedMapping[];
}

/** Saves the reviewer's MICR and payer alias mapping choices for one payment. */
export async function savePaymentMapping(
  paymentId: number,
  request: SaveMappingRequest,
): Promise<SaveMappingResponse> {
  let res: Response;
  try {
    res = await fetch(`/api/review/payments/${paymentId}/mappings`, {
      method: 'POST',
      headers: {
        Accept: 'application/json',
        'Content-Type': 'application/json',
        'X-Requested-With': 'XMLHttpRequest',
      },
      body: JSON.stringify(request),
      credentials: 'same-origin',
    });
  } catch {
    throw new Error('could not reach the server');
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
    const err = (json ?? {}) as { error?: string; message?: string };
    throw new Error(err.error ?? err.message ?? `request failed (${res.status})`);
  }
  return json as SaveMappingResponse;
}
