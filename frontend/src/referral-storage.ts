const draftKey = 'crump.referral';
const registrationKey = 'crump.registrationReferral';

function save(key: string, value: string) {
  try {
    if (value) localStorage.setItem(key, value);
    else localStorage.removeItem(key);
  } catch {
    // Registration still works when storage is disabled.
  }
}

export function saveDraft(code: string) {
  save(draftKey, code.trim());
}

export function readDraft() {
  try { return localStorage.getItem(draftKey) ?? ''; } catch { return ''; }
}

export function rememberRegistration(email: string, code: string) {
  save(registrationKey, code ? JSON.stringify({ email: email.trim().toLowerCase(), code }) : '');
}

function pending(): { email: string; code: string } | undefined {
  try {
    const saved = JSON.parse(localStorage.getItem(registrationKey) ?? 'null');
    if (typeof saved?.email === 'string' && typeof saved.code === 'string') return saved;
  } catch { /* No saved registration. */ }
}

export function resendCode(email: string) {
  const saved = pending();
  return saved?.email === email.trim().toLowerCase() ? saved.code : undefined;
}

export function clearRegistration(code?: string) {
  if (code && pending()?.code === code) save(registrationKey, '');
  if (code && readDraft() === code) saveDraft('');
}
