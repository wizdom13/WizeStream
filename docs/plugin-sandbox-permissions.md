# Isolated plugin permission declarations (candidate)

The isolated runtime accepts only explicit, signed manifest declarations and device-local consent for the active profile and exact package digest. An update must be reviewed again. Existing plugin packages without a declaration do not receive implicit network or saved setting grants.

```json
"sandbox": {
  "networkOrigins": ["https://media.example.com"],
  "preferenceKeys": ["quality"],
  "useLoginCookie": false
}
```

Origins are exact HTTPS origins on port 443, without paths, wildcards or credentials. Preference keys must be declared in the plugin settings and explicitly approved; the login cookie key is never part of the preference snapshot. Approved settings are read-only in the current isolated runtime and changed settings invalidate the session. Credentials must remain in the host; the login permission is reserved for a separately qualified host transport.

The plugin settings permission review is a preview. It does not switch installed plugins from the existing in-process implementation. Do not interpret it as a security guarantee before production registration and media routing are qualified.
