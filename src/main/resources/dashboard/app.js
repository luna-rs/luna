import {BotPage} from './bot.js';
import {FleetPage} from './fleet.js';
import {MapPage} from './map.js';
import {isSignedIn, signIn, signOut} from './session.js';

const signedOutView = document.getElementById('signed-out');
const signedInView = document.getElementById('signed-in');
const form = document.getElementById('sign-in');
const token = document.getElementById('token');
const message = document.getElementById('message');
const signOutMessage = document.getElementById('sign-out-message');
const toFleet = document.getElementById('to-fleet');
const toMap = document.getElementById('to-map');

const fleetPage = new FleetPage(endSession);
const mapPage = new MapPage(endSession);
const botPage = new BotPage(endSession);

function endSession() {
  showSignIn('Your session has ended. Sign in again.');
}

function showSignIn(text) {
  hideAllBut();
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
 * Hides every page, except the one that is about to be shown if there is one. A page that stays keeps its stream.
 */
function hideAllBut(shown) {
  [fleetPage, mapPage, botPage].filter(page => page !== shown).forEach(page => page.hide());
}

/**
 * Shows the page in the address: `#/bot/<username>` is one bot, `#/map` is the map, and anything else is the fleet.
 */
function showPage() {
  if (signedInView.hidden) {
    return;
  }
  const username = usernameIn(location.hash);
  const page = username !== undefined ? botPage : location.hash === '#/map' ? mapPage : fleetPage;
  hideAllBut(page);
  page.show(username);
  toFleet.ariaCurrent = page === fleetPage ? 'page' : null;
  toMap.ariaCurrent = page === mapPage ? 'page' : null;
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
  // Without an answer, the page keeps trying and says so.
  showSignedIn();
}
