/**
 * How long to wait for an answer about signing in.
 */
const ANSWER_MILLIS = 5000;

/**
 * Asks who is signed in with this browser.
 *
 * @returns {Promise<{signedInWith: string, username?: string}|null|undefined>} Null when nobody is, and undefined when
 * the server does not say.
 */
export async function whoIsSignedIn() {
  try {
    const response = await fetch('/api/me', {signal: AbortSignal.timeout(ANSWER_MILLIS)});
    if (response.ok) {
      return await response.json();
    }
    return response.status === 401 ? null : undefined;
  } catch {
    return undefined;
  }
}

/**
 * Asks which ways to sign in are turned on. Without an answer, both are offered.
 *
 * @returns {Promise<{account: boolean, token: boolean}>}
 */
export async function waysToSignIn() {
  try {
    const response = await fetch('/api/login', {signal: AbortSignal.timeout(ANSWER_MILLIS)});
    if (response.ok) {
      return await response.json();
    }
  } catch {
    // Signing in says what is wrong.
  }
  return {account: true, token: true};
}

/**
 * Signs in with `{username, password}` or `{token}`.
 *
 * @returns {Promise<{me?: {signedInWith: string, username?: string}, problem?: string}>} Who signed in, or what went
 * wrong.
 */
export async function signIn(credentials) {
  try {
    const response = await fetch('/api/login', {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify(credentials),
    });
    const answer = await response.json();
    return response.ok ? {me: answer} : {problem: answer.error ?? `The server answered ${response.status}.`};
  } catch {
    return {problem: 'The server did not answer.'};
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
