# 窗

![窗 - PICO Spatial](release/vibelab/window-poster-2560x1440.jpg)

> 累了就看看窗外吧

《窗》是一款面向 PICO Spatial 的空间氛围应用。应用通过真实 Portal
呈现一处明亮的夏日漫画街区：用户可以靠近、侧身或移动视角，
借助原生三维视差观察街道、建筑、树木和木窗之间的空间层次。

## 体验

- 无遮挡的木纹 PBR 窗框和浅窗台
- 一体化 3D 街区、道路、植被和城市设施
- 缓慢往返漂移的夏日积云天空
- 绿 8 秒、黄 2 秒、红 8 秒循环的发光信号灯
- 无任务、计时或复杂操作，打开即可观看

## 技术信息

- PICO Spatial SDK BOM 6.2.8
- Android Spatial / Kotlin / Compose
- Planar WindowContainer + Portal + PortalWorld
- 包名：`com.summerwindow.spatial`
- `compileSdk` / `targetSdk`：35
- Gradle 8.13 / Android Gradle Plugin 8.13.2
- JDK 17 构建

运行场景包含 282,426 个三角形和 11 个材质。三个 GLB 资源合计约
36.2MiB；天空与六个信号灯共享场景级 ECS 时钟。

## 构建

准备 Android SDK 和 JDK 17，然后在仓库根目录执行：

```sh
JAVA_HOME=/path/to/jdk17 \
  ./gradlew testDebugUnitTest assembleDebug assembleRelease \
  -Pkotlin.compiler.execution.strategy=in-process
```

产物：

- Debug：`app/build/outputs/apk/debug/app-debug.apk`
- Release：`app/build/outputs/apk/release/app-release-unsigned.apk`

Release APK 不配置私有签名，由分发平台统一签名。工程只使用 Google、
Maven Central、Gradle Plugin Portal 和 PICO Volcengine 公共仓库。

## 安装

```sh
pico-cli app install app/build/outputs/apk/debug/app-debug.apk \
  --device <device-serial> --replace

pico-cli app launch com.summerwindow.spatial \
  --activity .platform.LaunchActivity \
  --device <device-serial>
```

## 结构

- `app/src/main/java/com/summerwindow/spatial/content/CityScene.kt`：
  Portal、城市、木框、灯光及原生尺寸适配
- `app/src/main/java/com/summerwindow/spatial/content/TrafficSignalSystem.kt`：
  天空漂移与红绿灯 ECS 时钟
- `app/src/main/assets/city/anime_city.glb`：烘焙城市与天空
- `app/src/main/assets/city/window_frame.glb`：PBR 木窗框
- `app/src/main/assets/city/traffic_lenses.glb`：发光信号灯面
- `release/vibelab/`：Vibe Lab 发布文案、图标和宣传海报

## 素材说明

城市由参考图、生成式建模结果和程序化 Blender/Kotlin 几何组合重建。
建筑、道路与植被使用 Cycles 烘焙光照图集。木框颜色、法线和粗糙度
基于 Poly Haven `fine_grained_wood` CC0 素材。

详细资产来源和处理说明见
[`PROVENANCE.txt`](app/src/main/assets/city/PROVENANCE.txt)。
