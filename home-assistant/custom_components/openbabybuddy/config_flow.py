"""Pair or reauthorize from Settings → Devices & services."""
from urllib.parse import urlsplit

import voluptuous as vol
from homeassistant import config_entries
from homeassistant.exceptions import ConfigEntryAuthFailed
from homeassistant.helpers.selector import TextSelector, TextSelectorConfig, TextSelectorType
from homeassistant.helpers.update_coordinator import UpdateFailed

from . import DOMAIN, request

PASSWORD = TextSelector(TextSelectorConfig(type=TextSelectorType.PASSWORD))


def valid_origin(url):
    try:
        parsed = urlsplit(url)
        valid_scheme = parsed.scheme == "https" or (
            parsed.scheme == "http" and parsed.hostname in ("localhost", "127.0.0.1", "::1")
        )
        return (valid_scheme and parsed.hostname and not parsed.username and not parsed.password
                and not any((parsed.path, parsed.query, parsed.fragment)) and parsed.port != 0
                and "@" not in url and "\\" not in url)
    except ValueError:
        return False


class ConfigFlow(config_entries.ConfigFlow, domain=DOMAIN):
    VERSION = 1

    async def async_step_user(self, user_input=None):
        return await self._configure("user", user_input)

    async def async_step_reconfigure(self, user_input=None):
        return await self._configure("reconfigure", user_input, self._get_reconfigure_entry())

    async def async_step_reauth(self, entry_data):
        return await self.async_step_reauth_confirm()

    async def async_step_reauth_confirm(self, user_input=None):
        return await self._configure("reauth_confirm", user_input, self._get_reauth_entry())

    async def _configure(self, step, user_input, entry=None):
        errors = {}
        if user_input:
            data = dict(user_input)
            data["url"] = data["url"].strip().rstrip("/")
            data["token"] = data.get("token", "").strip()
            # A saved secret must never follow a change of server.
            if step == "reconfigure" and data["url"] == entry.data["url"] and not data["token"]:
                data["token"] = entry.data["token"]
            if not valid_origin(data["url"]):
                errors["url"] = "invalid_url"
            elif not data["token"]:
                errors["token"] = "token_required"
            else:
                try:
                    await request(self.hass, data)
                except ConfigEntryAuthFailed:
                    errors["base"] = "invalid_auth"
                except UpdateFailed:
                    errors["base"] = "cannot_connect"
                else:
                    if entry:
                        return self.async_update_reload_and_abort(entry, data=data)
                    return self.async_create_entry(title="OpenBabyBuddy", data=data)
        schema = vol.Schema({
            vol.Required("url", default=entry.data["url"] if entry else ""): str,
            (vol.Optional if step == "reconfigure" else vol.Required)("token"): PASSWORD,
            vol.Optional("bottle_ml", default=entry.data.get("bottle_ml", 0) if entry else 0):
                vol.All(vol.Coerce(int), vol.Range(min=0, max=5000)),
        })
        return self.async_show_form(step_id=step, data_schema=schema, errors=errors)
