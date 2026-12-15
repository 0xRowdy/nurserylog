"""Timestamps can be displayed as relative times by Home Assistant."""
from datetime import datetime, timezone
from homeassistant.components.sensor import SensorDeviceClass, SensorEntity
from . import CareEntity


async def async_setup_entry(hass, entry, async_add_entities):
    async_add_entities(LastCare(entry, kind) for kind in ("feed", "diaper", "sleep", "pump"))


class LastCare(CareEntity, SensorEntity):
    _attr_device_class = SensorDeviceClass.TIMESTAMP

    def __init__(self, entry, kind):
        super().__init__(entry, f"last_{kind}", f"Last {kind}")
        self.kind = kind

    @property
    def native_value(self):
        record = self.coordinator.data[self.kind]
        if record:
            return datetime.fromtimestamp((record["end"] or record["start"]) / 1000, tz=timezone.utc)
        return None
