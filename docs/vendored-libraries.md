# Vendored browser libraries

The files in `src/main/resources/static/js/vendor/` are served from the application itself because the Content-Security-Policy allows scripts only from
`'self'` (ADR-10). Each file is pinned by version in its name and by a Subresource Integrity hash in
the template that loads it.

| File | Version | Source | License |
|---|---|---|---|
| `d3-7.9.0.min.js` | D3 7.9.0 | `dist/d3.min.js` from the npm tarball `https://registry.npmjs.org/d3/-/d3-7.9.0.tgz` | ISC, see `d3-LICENSE.txt` |

The tarball was checked against the registry's published integrity
(`sha512-e1U46jVP+w7Iut8Jt8ri1YsPOvFpg46k+K8TpCb0P+zjCkjkPnV7WzfDJzMHy1LnA+wj5pLT1wjO901gLXeEhA==`).

To upgrade: download the new tarball, check its `sha512` against `npm view d3@<version> dist.integrity`,
copy `dist/d3.min.js` under a new versioned name, and update the `src` and `integrity` in
`templates/dashboard.html`:

```sh
echo "sha384-$(openssl dgst -sha384 -binary d3-<version>.min.js | base64 -w0)"
```
