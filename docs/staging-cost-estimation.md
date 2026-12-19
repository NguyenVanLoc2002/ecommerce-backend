# Staging monthly cost and approval gate

Target USD 0. The estimate assumes one VM, standard public GitHub runners, two static sites, synthetic traffic and unused allowances in the same billing accounts. Account usage, home-region capacity and billing controls still need owner evidence.

| Service | Proposed consumption / allowance to check | Cost exposure and control |
|---|---|---|
| OCI compute | One VM.Standard.A1.Flex, 2 OCPU × 744 h = 1,488 OCPU-h, 12 GB × 744 h = 8,928 GB-h in a long month | Confirm the tenancy's current Always Free monthly limits, eligible shape label and remaining allowance in the home region. Record screenshots with trial credits excluded. Stay on Free Tier. |
| Boot, data, backups | Start with one 50 GB boot volume. Verify aggregate 200 GB boot + block and five eligible backups against current tenancy limits | Include detached volumes, backup schedules and existing VMs. Off-VM encrypted recovery copy needs independent space. |
| Network | Forecast outbound bytes including image pulls at source, API responses and restore transfers; verify remaining outbound allowance (historically 10 TB/month), public IPv4 and gateway pricing in region | Use one instance, no LB, NAT gateway or extra reserved IP. Confirm cost for every networking line item. |
| Pages Free | 500 builds/month across account, one at a time, 20-minute timeout | Disable unnecessary previews. Only promote CI-verified commits. A Pages Function consumes the Workers quota separately. |
| R2 Standard | Shared 10 GB-month, 1M class A, 10M class B/month, free direct egress | Count smoke, backup, multipart, list and background cleanup requests. Overages bill automatically. Alerts and per-user limits cannot enforce zero spend. Keep integrations disabled until residual risk resolved. |
| GitHub | Public backend, standard Linux AMD64/ARM64 runners; public GHCR packages | Confirm package visibility, billing plan, artifact storage/retention and budgets. No larger runners. Keep approved and previous digests. |
| Tunnel / DNS | Existing owned zone and Free plan, outbound named tunnel | Verify account plan and hostname eligibility. Domain purchase or renewal is outside estimate. |
| Codex Cloud | Existing workspace entitlement | Owner to confirm included capacity and usage policy. |

Oracle documentation was inaccessible from the execution proxy (HTTP 403). Oracle figures above are planning inputs. Check the Always Free page, idle reclamation criteria over seven days, regional egress and IPv4 prices in the console before approval. A1 capacity and replacement timing are not guaranteed. Use recovery drills rather than artificial keepalive load.

Official references: [OCI Always Free](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm), [OCI networking](https://www.oracle.com/cloud/networking/pricing/), [Pages](https://developers.cloudflare.com/pages/platform/limits/), [R2](https://developers.cloudflare.com/r2/pricing/), [Tunnel](https://developers.cloudflare.com/tunnel/), [Actions billing](https://docs.github.com/en/billing/concepts/product-billing/github-actions), [Packages billing](https://docs.github.com/en/billing/concepts/product-billing/github-packages).

Verified Pages and R2 tables using Cloudflare's official cloudflare-docs repository. If the owner requires an enforceable zero bill and the account cannot cap R2 consumption, a free fallback for approval is static Pages plus synthetic local object storage on the approved A1 volume. That fallback cannot certify R2 integration. Leave staging offline if OCI eligibility or recovery capacity cannot be confirmed.

GitHub's current official github/docs billing sources confirm free standard hosted runner use in public repositories and free public package usage. The release workflow additionally transfers one compressed image artifact between jobs; budget the measured artifact size and one-day retention before approval.
