# Why I built GV-Connect

I wanted to keep track of everyday driving in my Grand Vitara without a subscription. Trip duration, average speed, and my own driving history were the features I cared about. GV-Connect keeps that data on my phone and lets me export it when I choose.

My Grand Vitara has a **SmartPlay Pro+ Clarion DA2-M20E** head unit, firmware **0750**, part **3A102-76T00**. I first inspected the official firmware package and SmartPlay Pro Sync app to understand what interfaces were available. The head unit exposed no developer shell in my tests. The companion app handled updates and static vehicle information. I found no continuous live telemetry feed there, so I moved to Android Auto.

I built SensorProbe on Zorin OS and captured an Android Auto diagnostic report from the vehicle. These are observations from that setup. A diagnostic sensor ID indicates host support, and the public Car App Library can expose fewer properties on a particular host.

| Observed sensor | ID | How GV-Connect uses it |
| --- | ---: | --- |
| Speed | 2 | Raw speed with display speed as a fallback. Used for distance and speed statistics. |
| Parking brake | 6 | Observed by the diagnostic. Car App Library 1.4 has no public listener for it. |
| Night mode | 9 | The HUD uses the night mode reported by the Android Auto host. |
| Location | 10 | Observed in the diagnostic. The current app leaves it unused. |
| Driving status | 11 | Observed in the diagnostic. The app derives motion from speed. |
| Accelerometer | 14 | Optional rough-road signal when the host supplies usable data. |
| GPS satellite | 17 | Observed in the diagnostic. The current app leaves it unused. |
| Gyroscope | 18 | Optional cornering signal when the host supplies usable data. |

The diagnostic did not expose fuel level, estimated range, odometer or mileage, radio, car control, or vendor extensions. The reported fuel type was static petrol metadata.

The earliest Android Auto build failed host validation when sideloaded. My local DHU experiments with Shizuku and AAMaKer let me continue testing on Zorin OS using an **800 × 480, 160 dpi, 60 fps, touch** profile. That history explains the development route. It does not establish acceptance on other hosts or on current Android Auto releases.

The early Trip Logger saved trip details. GV-Connect added multiple drivers, reports, and a vehicle-only recording mode. A planned second phase would explore an independent, read-only OBD-II and ESP32 logger for fuel and mileage. This repository does not currently read those values.
