"""Current timers for automations and dashboard indicators."""
from homeassistant.components.binary_sensor import BinarySensorDeviceClass, BinarySensorEntity
from . import CareEntity


async def async_setup_entry(hass, entry, async_add_entities):
    async_add_entities(
        Running(entry, kind, label)
        for kind, label in (("sleep", "Sleeping"), ("feed", "Feeding"), ("pump", "Pumping"))
    )


class Running(CareEntity, BinarySensorEntity):
    _attr_device_class = BinarySensorDeviceClass.RUNNING

    def __init__(self, entry, kind, name):
        super().__init__(entry, f"active_{kind}", name)
        self.kind = kind

    @property
    def is_on(self):
        return bool((self.coordinator.data[self.kind] or {}).get("running"))
