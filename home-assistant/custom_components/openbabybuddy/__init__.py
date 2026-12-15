"""Connect a Home Assistant device to one private family journal."""
from datetime import timedelta
import logging

from aiohttp import ClientError

from homeassistant.const import Platform
from homeassistant.exceptions import ConfigEntryAuthFailed, HomeAssistantError
from homeassistant.helpers.aiohttp_client import async_get_clientsession
from homeassistant.helpers.update_coordinator import CoordinatorEntity, DataUpdateCoordinator, UpdateFailed

DOMAIN = "openbabybuddy"
PLATFORMS = [Platform.SENSOR, Platform.BINARY_SENSOR, Platform.BUTTON]


async def request(hass, config, action=None):
    """Only send the dedicated token to the configured origin."""
    try:
        async with async_get_clientsession(hass).request(
            "POST" if action else "GET",
            config["url"] + "/api/home-assistant",
            headers={"Authorization": "Bearer " + config["token"]},
            json=action, timeout=10, allow_redirects=False,
        ) as response:
            if response.status in (401, 403):
                raise ConfigEntryAuthFailed("Check your OpenBabyBuddy token")
            if response.status == 409:
                raise HomeAssistantError("Check the current timer in OpenBabyBuddy")
            if response.status != 200:
                raise UpdateFailed(f"OpenBabyBuddy returned HTTP {response.status}")
            result = await response.json()
            if not isinstance(result, dict) or (not action and not {"feed", "diaper", "sleep", "pump"} <= result.keys()):
                raise UpdateFailed("Unexpected OpenBabyBuddy response")
            return result
    except (ClientError, TimeoutError, ValueError) as err:
        raise UpdateFailed("Cannot reach OpenBabyBuddy") from err


async def async_setup_entry(hass, entry):
    async def refresh():
        return await request(hass, entry.data)

    coordinator = DataUpdateCoordinator(
        hass, logging.getLogger(__name__), config_entry=entry, name=DOMAIN,
        update_interval=timedelta(seconds=30), update_method=refresh, always_update=False,
    )
    await coordinator.async_config_entry_first_refresh()
    entry.runtime_data = coordinator
    await hass.config_entries.async_forward_entry_setups(entry, PLATFORMS)
    return True


async def async_unload_entry(hass, entry):
    return await hass.config_entries.async_unload_platforms(entry, PLATFORMS)


class CareEntity(CoordinatorEntity):
    _attr_has_entity_name = True

    def __init__(self, entry, key, name):
        super().__init__(entry.runtime_data)
        self._attr_name = name
        self._attr_unique_id = f"{entry.entry_id}_{key}"
        self._attr_device_info = {
            "identifiers": {(DOMAIN, entry.entry_id)},
            "name": "OpenBabyBuddy",
            "configuration_url": entry.data["url"],
        }
