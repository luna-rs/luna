import {readAddress} from './address.js';
import {BotPage} from './bot.js';
import {EconomyPage} from './economy.js';
import {FleetPage} from './fleet.js';
import {HealthPage} from './health.js';
import {HistoryPage} from './history.js';
import {ItemPage} from './item.js';
import {PopulationPage} from './population.js';
import {signIn, signOut, waysToSignIn, whoIsSignedIn} from './session.js';
import {SocialPage} from './social.js';

const signedOutView = document.getElementById('signed-out');
const signedInView = document.getElementById('signed-in');
const accountForm = document.getElementById('account-sign-in');
const username = document.getElementById('username');
const password = document.getElementById('password');
const tokenForm = document.getElementById('token-sign-in');
const token = document.getElementById('token');
const message = document.getElementById('message');
const signedInAs = document.getElementById('signed-in-as');
const signOutMessage = document.getElementById('sign-out-message');
const links = document.querySelectorAll('header nav a');

const fleetPage = new FleetPage(endSession);
const botPage = new BotPage(endSession);

/**
 * The pages that are about more than the bots that are online now, by the name of their view.
 */
const insightPages = {
  population: new PopulationPage(endSession),
  social: new SocialPage(endSession),
  history: new HistoryPage(endSession),
  health: new HealthPage(endSession),
  economy: new EconomyPage(endSession),
  item: new ItemPage(endSession),
};

function endSession() {
  showSignIn('Your session has ended. Sign in again.');
}

async function showSignIn(text) {
  hideAllBut();
  signedInView.hidden = true;
  signedOutView.hidden = false;
  message.textContent = text;
  const ways = await waysToSignIn();
  accountForm.hidden = !ways.account;
  tokenForm.hidden = !ways.token;
  (ways.account ? username : token).focus();
}

/**
 * Shows the pages to whoever signed in, or to somebody the server has not named yet.
 */
function showSignedIn(me) {
  signedInAs.textContent = me === undefined ? '' : me.username ?? 'Signed in with the token';
  signedOutView.hidden = true;
  signedInView.hidden = false;
  showPage();
}

/**
 * Hides every page, except the one that is about to be shown if there is one. A page that stays keeps its stream.
 */
function hideAllBut(shown) {
  [fleetPage, botPage, ...Object.values(insightPages)].filter(page => page !== shown).forEach(page => page.hide());
}

/**
 * Shows the page in the address: `#/bot/<username>` is one bot, `#/map` is the map of the fleet, `#/bosses` is how
 * often bots killed each boss, each of the {@link insightPages} has its own, and anything else is the home page. All but
 * the first can say what to show there, see {@link FleetPage}.
 */
function showPage() {
  if (signedInView.hidden) {
    return;
  }
  const {bot, view, asked} = readAddress(location.hash);
  if (bot !== undefined) {
    hideAllBut(botPage);
    botPage.show(bot);
  } else {
    const page = insightPages[view];
    hideAllBut(page ?? fleetPage);
    if (page) {
      page.show(asked);
    } else {
      fleetPage.show(view, asked);
    }
  }
  // An item is a part of the economy.
  const section = view === 'item' ? 'economy' : view;
  links.forEach(link => link.ariaCurrent = readAddress(link.hash).view === section ? 'page' : null);
}

/**
 * Signs in with what a form holds when it is submitted, and empties its secret field.
 *
 * @param form The form.
 * @param secret The field with the password or token.
 * @param credentials Reads what to sign in with from the form's fields.
 */
function signInWith(form, secret, credentials) {
  form.addEventListener('submit', async event => {
    event.preventDefault();
    message.textContent = '';
    const button = form.querySelector('button');
    button.disabled = true;
    const {me, problem} = await signIn(credentials());
    button.disabled = false;
    secret.value = '';
    if (me) {
      showSignedIn(me);
    } else {
      message.textContent = problem;
      secret.focus();
    }
  });
}

signInWith(accountForm, password, () => ({username: username.value, password: password.value}));
signInWith(tokenForm, token, () => ({token: token.value}));

document.getElementById('sign-out').addEventListener('click', async () => {
  signOutMessage.textContent = '';
  if (await signOut()) {
    // A fresh page without its address keeps nothing of what was shown.
    history.replaceState(null, '', '/');
    location.reload();
  } else {
    signOutMessage.textContent = 'The server did not answer. You are still signed in.';
  }
});

addEventListener('hashchange', showPage);

// The link to the view that is shown would only add another step to the history.
document.querySelector('header').addEventListener('click', event => {
  const link = event.target.closest('a');
  if (link && !event.ctrlKey && !event.metaKey && !event.shiftKey
      && readAddress(link.hash).view === readAddress(location.hash).view) {
    event.preventDefault();
  }
});

const me = await whoIsSignedIn();
if (me === null) {
  showSignIn('');
} else {
  // Without an answer, the page keeps trying and says so.
  showSignedIn(me);
}
