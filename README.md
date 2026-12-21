# 🔥FireHomeTV

FireHomeTV is a custom Android/Fire TV home screen built for older Amazon Fire TV devices. Currently only works with Fire Stick 2nd Gen

It has a clean launcher interface with a customizable app dock, system clock and date, an optional wallpaper, quick access to Fire TV settings, and a home-button watcher that returns the device to FireHome when the Amazon launcher opens.



## ✨Features

- Configurable app dock
- Grid view of installed TV apps
- System time and date 
- Custom wallpaper
- Quick access to Fire TV Home and Settings
- Long-press dock actions for moving or removing apps
- Automatic launch after device boot



## ⚙️How it Works

Fire OS does not allow every app to replace the default launcher. FireHomeTV works around this by monitoring Android system logs for `CATEGORY_HOME` activity and bringing its own `MainActivity` back to the foreground.

The `LogWatcherService`:

- Runs as a foreground service
- Reads filtered `logcat` output
- Detects when the Amazon launcher receives a HOME request
- Returns to FireHomeTV
- Automatically starts after boot
- Suppresses interception briefly when Fire TV Home or Settings is opened intentionally



## App Dock

The dock contains a default set of apps:

- ▶️ YouTube
- 🎬 Netflix
- 📦 Amazon Video
- 🎮 Steam Link
- 📂 AnExplorer

Open **All apps**, then long-press or hold OK on an app to add or remove it from the dock.

Long-press an existing dock item to:

- Move it left
- Move it right
- Remove it from the dock
- Cancel

Dock choices are saved locally using `SharedPreferences`.



    
## 🖼️ Wallpaper

Place an image named `firehome.jpg` in the device's external storage root:

```text
/sdcard/firehome.jpg
```




## 🛠️Installation guide

You will need adb on your main computer and connect to the firestick on the same network using
```
adb connect <IP address of Firestick>:5555
```
Then will have to cd into the directory you have installed the FireHome for example `cd ~\Downloads` if its in the downloads folder in you will need to then:
```
adb install -r FireHome/app/build/outputs/apk/debug/app-debug.apk
```
Next to enable home button detection:
```
adb shell pm grant com.farhan.firehome android.permission.READ_LOGS
```
Thats basically it