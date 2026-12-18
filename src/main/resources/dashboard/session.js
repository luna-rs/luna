/**
 * How long to wait when asking whether somebody is signed in.
 */
const ANSWER_MILLIS = 5000;

/**
 * Asks whether this browser is signed in.
 *
 * @returns {Promise<boolean|undefined>} Undefined when the server does not say.
 */
export async function isSignedIn() {
  try {
    const response = await fetch('/api/me', {signal: AbortSignal.timeout(ANSWER_MILLIS)});
    if (response.ok) {
      return true;
    }
    return response.status === 401 ? false : undefined;
  } catch {
    return undefined;
  }
}

/**
 * Signs in with the dashboard's token.
 *
 * @returns {Promise<string|undefined>} What went wrong, if anything did.
 */
export async function signIn(token) {
  try {
    const response = await fetch('/api/login', {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({token}),
    });
    return response.ok ? undefined : (await response.json()).error ?? `The server answered ${response.status}.`;
  } catch {
    return 'The server did not answer.';
  }
}

/**
 * Ends the session.
 *
 * @returns {Promise<boolean>} Whether it ended.
 */
export async function signOut() {
  try {
    return (await fetch('/api/logout', {method: 'POST'})).ok;
  } catch {
    return false;
  }
}
