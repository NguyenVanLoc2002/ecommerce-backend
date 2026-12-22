# Restore or roll back staging

Before each promotion, record backend/scanner digests, both Pages deployment IDs, Flyway schema version and R2 configuration epoch. Pause writers and workers during a coordinated snapshot. From the approved checkout define a shell array:

~~~bash
dc=(docker compose --env-file /etc/ecommerce-staging/release.env -f docker-compose.staging.yml)
set -eo pipefail
umask 077
"${dc[@]}" exec -T db sh -ec 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb-dump -uroot --single-transaction --routines --events --triggers ecommerce_staging' |
  gzip | age -r "$BACKUP_RECIPIENT" -o "$NEW_BACKUP_PATH"
sha256sum "$NEW_BACKUP_PATH"
~~~

Use a new backup filename each time. Copy ciphertext, checksum, release metadata and independently encrypted configuration off the boot volume into owner-approved free capacity. Keep decryption identity separately. Persist Redis AOF/manifest together using a stopped-volume snapshot if reservations or sessions must survive. Retain the referenced R2 object versions/keys across the recovery window. Record timestamp and measured recovery point. Resume only after confirming the copy.

If health or smoke fails, stop traffic and workers. If the previous app supports the migrated schema, restore the prior release.env digests, run deploy.sh and roll both Pages projects back to the recorded deployments. For incompatible Flyway changes, restore the database backup into a fresh isolated database volume and restore matching Redis and app configuration. Never repair the Flyway history or overwrite the only database copy.

~~~bash
# On the fresh isolated recovery stack, with only the empty DB running:
sha256sum -c "$CHECKSUM_FILE"
age -d -i "$RECOVERY_IDENTITY" "$BACKUP_PATH" | gzip -dc |
  "${dc[@]}" exec -T db sh -ec 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot ecommerce_staging'
~~~

Verify row counts, Flyway validate, synthetic login/order, asset reads, scanner freshness and denial of anonymous private reads. Restore canonical catalog aliases consistently with storage-deployment.md. Reopen traffic only after both sites pass Chromium refresh/logout. Measure elapsed recovery time. If OCI reclaims the VM, reacquire eligible A1 capacity, rerun bootstrap on a clean host, retrieve off-host backups and digests, rotate tunnel credentials and repeat this restore. If capacity is unavailable, keep staging offline. Rehearse without deleting the original VM.

An AMD64 MariaDB 11.4 synthetic rehearsal dumped one business-like row, compressed and encrypted it with age, checked the ciphertext hash, decrypted to a fresh schema and verified the original ID and state. Cross-host restore, R2 consistency, Redis state and OCI reclamation remain deployment drills.
