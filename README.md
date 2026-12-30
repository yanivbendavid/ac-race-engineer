# AC Race Engineer

Lap coaching for Assetto Corsa: a Windows helper records your laps and serves
them to an Android app over home Wi-Fi. The app isn't built yet.

- `pc-helper/`: the helper. See `pc-helper/README.txt` for setup.
- Tests: `python3 pc-helper/tests/test_helper.py` (Python 3.13, no packages needed)
- Windows zip: `python3 pc-helper/build.py python-3.13.9-embed-amd64.zip out.zip`,
  using the embeddable Python from python.org.

Tested with simulated laps, not yet with the real game.
