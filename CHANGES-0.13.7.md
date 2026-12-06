# Aurea IPTV Player 0.13.7

## Updates install over the previous version again
- Builds 0.13.4 to 0.13.6 were each signed with a different, throwaway key, so Android refused
  to install one over another ("App not installed"). The build now always signs with the saved
  project key and checks the result, so from this version on every update installs over the last
  one and keeps your data.
- **One last time:** back up (Settings › Backup & restore), uninstall the installed version,
  install 0.13.7, then restore.

No other changes since 0.13.6.
