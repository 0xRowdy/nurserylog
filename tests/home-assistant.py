"""Integration smoke test. Run only in the isolated containers in docs/home-assistant.md."""
import asyncio
from pathlib import Path
import tempfile
import zipfile

import aiohttp
from homeassistant import bootstrap, loader
from homeassistant.core import HomeAssistant
from homeassistant.const import __version__
from homeassistant.helpers import entity_registry as er

ORIGIN = "http://127.0.0.1:9182"


async def exercise(hass, client):
    async with client.post(ORIGIN + "/api/obb/home-assistant", json={}) as res:
        assert res.status == 200
        token = (await res.json())["token"]
    flow = hass.config_entries.flow
    step = await flow.async_init("openbabybuddy", context={"source": "user"})
    assert step["type"] == "form", step["type"]
    params = {"url": ORIGIN, "token": "invalid", "bottle_ml": 75}
    for invalid in ("http://family.example", "https://family.example/path", "https://user@family.example"):
        error = await flow.async_configure(step["flow_id"], user_input={**params, "url":invalid})
        assert error["errors"]["url"] == "invalid_url"
    error = await flow.async_configure(step["flow_id"], user_input=params)
    assert error["errors"]["base"] == "invalid_auth"
    params["token"] = token
    created = await flow.async_configure(step["flow_id"], user_input=params)
    assert created["type"] == "create_entry", created["type"]
    await hass.async_block_till_done()
    entry = created["result"]
    assert entry.state.value == "loaded", entry.state
    entities = er.async_entries_for_config_entry(er.async_get(hass), entry.entry_id)
    ids = {e.unique_id.removeprefix(entry.entry_id + "_"): e.entity_id for e in entities}
    assert len(ids) == 18, ids
    assert len({e.device_id for e in entities}) == 1 and entities[0].device_id

    async def press(key):
        await hass.services.async_call("button", "press", {"entity_id":ids[key]}, blocking=True)

    def value(key):
        return hass.states.get(ids[key]).state

    await press("wet")
    assert value("last_diaper") not in ("unknown", "unavailable")
    await press("sleep")
    assert value("active_sleep") == "on"
    await press("wake")
    assert value("active_sleep") == "off"
    for action in ("dirty", "both"):
        await press(action)
    for action in ("nurse-left", "nurse-right", "pump"):
        key = "pump" if action == "pump" else "feed"
        await press(action)
        assert value("active_" + key) == "on"
        await press("finish-" + key)
        assert value("active_" + key) == "off"
        assert value("last_" + key) not in ("unknown", "unavailable")
    await press("bottle")
    async with client.get(ORIGIN + "/api/obb/state") as res:
        state = await res.json()
    assert any(e.get("amountMl") == 75 for e in state["entries"])
    assert len(state["entries"]) == 8
    step = await flow.async_init("openbabybuddy", context={"source":"reconfigure", "entry_id":entry.entry_id})
    volume_only = step["data_schema"]({"url":ORIGIN, "bottle_ml":90})
    assert "token" not in volume_only
    error = await flow.async_configure(step["flow_id"], user_input={**volume_only, "url":"https://other.invalid"})
    assert error["errors"]["token"] == "token_required"
    result = await flow.async_configure(step["flow_id"], user_input=volume_only)
    assert result["reason"] == "reconfigure_successful"
    await hass.async_block_till_done()
    assert entry.data["token"] == token
    await press("bottle")
    async with client.get(ORIGIN + "/api/obb/state") as res:
        assert (await res.json())["entries"][0]["amountMl"] == 90

    async with client.post(ORIGIN + "/api/obb/home-assistant", json={}) as res:
        params["token"] = (await res.json())["token"]
    # A 401 on the next poll must request a fresh token, even at the same URL.
    await entry.runtime_data.async_refresh()
    await hass.async_block_till_done()
    (reauth,) = flow.async_progress_by_handler("openbabybuddy", match_context={"source":"reauth"})
    assert reauth["step_id"] == "reauth_confirm"
    error = await flow.async_configure(reauth["flow_id"], user_input={**params, "token":token})
    assert error["errors"]["base"] == "invalid_auth"
    result = await flow.async_configure(reauth["flow_id"], user_input=params)
    assert result["reason"] == "reauth_successful"
    await hass.async_block_till_done()
    assert entry.state.value == "loaded"
    await press("wet")
    params["bottle_ml"] = 0
    step = await flow.async_init("openbabybuddy", context={"source":"reconfigure", "entry_id":entry.entry_id})
    result = await flow.async_configure(step["flow_id"], user_input=params)
    assert result["type"] == "abort" and result["reason"] == "reconfigure_successful"
    await hass.async_block_till_done()
    assert entry.state.value == "loaded"
    assert not hass.states.get(ids["bottle"])
    assert not er.async_get(hass).async_get(ids["bottle"])
    await press("wet")
    print(f"Home Assistant {__version__} passed setup, 18 grouped entities, all buttons, token rotation, 401 reauthentication and reconfiguration", flush=True)
    await hass.config_entries.async_unload(entry.entry_id)


async def main():
    with tempfile.TemporaryDirectory() as config:
        with zipfile.ZipFile("/test/component.zip") as archive:
            archive.extractall(config)
        hass = HomeAssistant(config)
        loader.async_setup(hass)
        hass.config.skip_pip = True
        await bootstrap.async_from_config_dict({"homeassistant": {"name":"Synthetic test", "time_zone":"UTC"}}, hass)
        try:
            async with aiohttp.ClientSession(cookie_jar=aiohttp.CookieJar(unsafe=True), headers={"Origin":ORIGIN}) as client:
                async with client.post(ORIGIN + "/api/obb/setup", json={
                    "code":Path("/test/setup-code").read_text().strip(), "name":"Tester",
                    "baby":{"name":"Test","birthDate":"2025-01-01","units":"metric"},
                }) as res:
                    assert res.status == 200
                await exercise(hass, client)
        finally:
            await hass.async_stop(force=True)


asyncio.run(main())
