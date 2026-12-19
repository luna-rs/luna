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
 * Writes the time of day of a moment in epoch milliseconds.
 */
export function clock(time) {
  return new Date(time).toLocaleTimeString();
}
