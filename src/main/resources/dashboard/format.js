const exact = new Intl.NumberFormat('en');

const short = new Intl.NumberFormat('en', {notation: 'compact', maximumFractionDigits: 1});

/**
 * Writes a number in full: 28,900.
 */
export function number(value) {
  return exact.format(value);
}

/**
 * Writes a number with K and M once it has five digits: 28.9K.
 */
export function compact(value) {
  return (Math.abs(value) < 10000 ? exact : short).format(value);
}

/**
 * Writes minutes by their two largest units: 2 h 5 m.
 */
export function minutes(count) {
  return count < 1 ? '< 1 m' : count < 60 ? `${count} m` : duration(count * 60_000);
}

/**
 * Writes an amount of memory, given in mebibytes: 4.9 GiB.
 */
export function memory(mebibytes) {
  return `${(mebibytes / 1024).toFixed(1).replace('.0', '')} GiB`;
}

/**
 * Writes how many items a stack has as the game does, rounded down: 99999, then 100K and from ten million on 10M.
 */
export function stackAmount(amount) {
  if (amount < 100_000) {
    return String(amount);
  }
  return amount < 10_000_000 ? `${Math.floor(amount / 1000)}K` : `${Math.floor(amount / 1_000_000)}M`;
}

/**
 * Writes a length of time by its two largest units: 2 h 5 m.
 */
export function duration(millis) {
  const seconds = Math.max(0, Math.floor(millis / 1000));
  const minutes = Math.floor(seconds / 60);
  const hours = Math.floor(minutes / 60);
  if (minutes === 0) {
    return `${seconds} s`;
  }
  if (hours === 0) {
    return `${minutes} m ${seconds % 60} s`;
  }
  return hours < 24 ? `${hours} h ${minutes % 60} m` : `${Math.floor(hours / 24)} d ${hours % 24} h`;
}

/**
 * Writes how long ago something was by its largest unit: 2 h ago.
 */
export function ago(millis) {
  const minutes = Math.max(0, Math.floor(millis / 60_000));
  if (minutes === 0) {
    return 'just now';
  }
  if (minutes < 60) {
    return `${minutes} m ago`;
  }
  const hours = Math.floor(minutes / 60);
  return hours < 48 ? `${hours} h ago` : `${Math.floor(hours / 24)} d ago`;
}

/**
 * Writes the time of day of a moment in epoch milliseconds.
 */
export function clock(time) {
  return new Date(time).toLocaleTimeString();
}
