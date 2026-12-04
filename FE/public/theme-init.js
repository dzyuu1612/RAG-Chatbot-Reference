(() => {
  let storedTheme = null;
  try {
    storedTheme = window.localStorage.getItem('blueai-theme');
  } catch {
    // Ignore localStorage access errors in restricted browsing contexts.
  }
  const prefersDark = window.matchMedia?.('(prefers-color-scheme: dark)').matches ?? false;
  const isDark = storedTheme === 'dark' || (storedTheme !== 'light' && prefersDark);
  document.documentElement.classList.toggle('dark', isDark);
  document.documentElement.style.colorScheme = isDark ? 'dark' : 'light';
  document.documentElement.style.backgroundColor = isDark ? '#060B14' : '#F8FAFD';
  document.querySelector('#theme-color')?.setAttribute('content', isDark ? '#060B14' : '#F8FAFD');
})();
