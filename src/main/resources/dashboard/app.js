const form = document.getElementById('sign-in');
const token = document.getElementById('token');
const message = document.getElementById('message');
const signedIn = document.getElementById('signed-in');

function show(isSignedIn) {
  form.hidden = isSignedIn;
  signedIn.hidden = !isSignedIn;
}

async function signIn(event) {
  event.preventDefault();
  message.textContent = '';
  try {
    const response = await fetch('/api/login', {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({token: token.value}),
    });
    if (response.ok) {
      show(true);
    } else {
      message.textContent = (await response.json()).error;
    }
  } catch {
    message.textContent = 'The server did not answer.';
  }
  token.value = '';
}

async function signOut() {
  const response = await fetch('/api/logout', {method: 'POST'});
  show(!response.ok);
}

form.addEventListener('submit', signIn);
document.getElementById('sign-out').addEventListener('click', signOut);
show((await fetch('/api/me')).ok);
