# Codex Cloud backend launcher

The Cloud bootstrap owns `/workspace/.ecommerce-cloud/start`. The backend repository carries the storage change as a patch for the owner of the published environment. Apply the two changes in storage-launcher.patch to the script that generates this launcher, publish the updated environment, then verify them on a fresh instance. Applying the patch only to a running instance lasts for that instance.

The backend inherits storage variables exactly as supplied. The launcher clears storage variables from its own environment after launching the JVM and before starting frontend processes. To test a configuration change, use a fresh isolated instance: a backend already passing the launcher health check is reused.

Verify with synthetic sentinel values for unset, empty, false and true on each storage group. Inspect only presence and flag state. Run a real object round trip only against an explicitly identified dev/test bucket using a disposable key. The separate .ecommerce-development smoke/e2e harness intentionally starts its child JVM with a clean environment. Keep real Cloud credentials out of that harness.
