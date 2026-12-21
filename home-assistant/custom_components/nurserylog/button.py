"""One press writes one care action. Failed writes are never retried."""
from homeassistant.components.button import ButtonEntity
from homeassistant.exceptions import ConfigEntryAuthFailed, HomeAssistantError
from homeassistant.helpers import entity_registry as er
from homeassistant.helpers.update_coordinator import UpdateFailed

from . import DOMAIN, CareEntity, request

ACTIONS = {
    "wet": "Log wet diaper", "dirty": "Log dirty diaper", "both": "Log wet and dirty diaper",
    "sleep": "Start sleep", "wake": "End sleep",
    "nurse-left": "Start nursing left", "nurse-right": "Start nursing right",
    "finish-feed": "End feed", "pump": "Start pumping", "finish-pump": "End pumping",
}


async def async_setup_entry(hass, entry, async_add_entities):
    buttons = [LogButton(entry, action, name) for action, name in ACTIONS.items()]
    if amount := entry.data.get("bottle_ml"):
        buttons.append(LogButton(entry, "bottle", f"Log {amount} mL bottle"))
    else:
        registry = er.async_get(hass)
        if entity_id := registry.async_get_entity_id("button", DOMAIN, f"{entry.entry_id}_bottle"):
            registry.async_remove(entity_id)
    async_add_entities(buttons)


class LogButton(CareEntity, ButtonEntity):
    def __init__(self, entry, action, name):
        super().__init__(entry, action, name)
        self.config = entry.data
        self.payload = {"action": action}
        if action == "bottle":
            self.payload["amountMl"] = entry.data["bottle_ml"]

    async def async_press(self):
        try:
            await request(self.hass, self.config, self.payload)
        except (ConfigEntryAuthFailed, UpdateFailed) as err:
            raise HomeAssistantError("Could not confirm the update. Check the journal before retrying.") from err
        await self.coordinator.async_refresh()
