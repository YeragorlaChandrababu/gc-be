# Restricted runtime trial

This optional overlay is tested in disposable CI only. Existing installations continue to use their current credentials. Do not enable it by itself on the home server.

After schema migrations, the database owner can provision the role once with psql -X -v ON_ERROR_STOP=1 and runtime-role.sql. It initially cannot log in. Use interactive psql \password gc_application and then ALTER ROLE gc_application LOGIN after setting a unique password. Supply GC_RUNTIME_PASSWORD privately to Compose. Never commit .env or print rendered Compose secrets.

The overlay disables startup migrations for the restricted API. Before production cutover, add a separate migration job, persist this overlay in all deploy/recovery commands, and test an isolated restore including recreation of roles and grants. The current backup omits ownership and privileges. Keep the existing admin login for maintenance. Check effective privileges and run registration, sync, photo, match and correction tests on a restored copy first. Review grants on new schema objects explicitly.

CPU, JVM and pool settings are trial limits. Monitor peak memory, latency, pool waits and restore overlap before adopting them. Removing the optional overlay and recreating the API restores base settings without changing database contents.
