import {FleetPage} from './fleet.js';
import {isSignedIn, signIn, signOut} from './session.js';

const signedOutView = document.getElementById('signed-out');
const signedInView = document.getElementById('signed-in');
const form = document.getElementById('sign-in');
const token = document.getElementById('token');
const message = document.getElementById('message');
const signOutMessage = document.getElementById('sign-out-message');
const botPage = document.getElementById('bot');
const botUsername = document.getElementById('bot-username');

const fleetPage = new FleetPage(() => showSignIn('Your session has ended. Sign in again.'));

function showSignIn(text) {
  fleetPage.hide();
  signedInView.hidden = true;
  signedOutView.hidden = false;
  message.textContent = text;
  token.focus();
}

function showSignedIn() {
  signedOutView.hidden = true;
  signedInView.hidden = false;
  showPage();
}

/**
 * Shows the page in the address: `#/bot/<username>` is one bot, and anything else is the fleet.
 */
function showPage() {
  if (signedInView.hidden) {
    return;
  }
  const username = usernameIn(location.hash);
  botPage.hidden = username === undefined;
  if (username === undefined) {
    fleetPage.show();
  } else {
    fleetPage.hide();
    botUsername.textContent = username;
  }
}

function usernameIn(hash) {
  const username = /^#\/bot\/(.+)$/.exec(hash)?.[1];
  try {
    return username && decodeURIComponent(username);
  } catch {
    // Somebody typed a percent sign that escapes nothing.
    return undefined;
  }
}

form.addEventListener('submit', async event => {
  event.preventDefault();
  message.textContent = '';
  const problem = await signIn(token.value);
  token.value = '';
  if (problem === undefined) {
    showSignedIn();
  } else {
    message.textContent = problem;
  }
});

document.getElementById('sign-out').addEventListener('click', async () => {
  signOutMessage.textContent = '';
  if (await signOut()) {
    // A fresh page keeps nothing of what was shown.
    location.reload();
  } else {
    signOutMessage.textContent = 'The server did not answer. You are still signed in.';
  }
});

addEventListener('hashchange', showPage);

if (await isSignedIn() === false) {
  showSignIn('');
} else {
  // Without an answer, the fleet page keeps trying and says so.
  showSignedIn();
}
