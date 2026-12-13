# Development

Any contribution is welcomed!
There are no real formal contribution guidelines right now, they will maybe come later.

## Repository Structure

- [app](app) - Contains the XPipe daemon implementation and the XPipe desktop application
- [dist](dist) - Tools to create a distributable package of XPipe
- [ext](ext) - Available XPipe extensions. Essentially every concrete feature implementation is implemented as an extension
- [lang](lang) - Translations of the application
- [gradle](gradle) - Shared gradle build scripts

## Development Setup

You need to have JDK for Java 27 installed to compile the project.
If you are on Linux or macOS, you can easily accomplish that by using [SDKMAN](https://sdkman.io/) and running
```bash
curl -s "https://get.sdkman.io" | bash
. "$HOME/.sdkman/bin/sdkman-init.sh"
sdk install java 27.0.1-zulu
sdk default java 27.0.1-zulu
```

On Windows, you have to manually install a JDK, e.g. from [Azul](https://www.azul.com/downloads/?version=java-27-sts&package=jdk#zulu).

You can configure a few development options in the file `app/dev.properties` which will be automatically generated when gradle is first run.

You need to have an up-to-date version of XPipe installed on your local system in order to properly
run XPipe in a development environment.
This is due to the fact that some components are only included in the release version and not in this repository.
XPipe is able to automatically detect your local installation and fetch the required
components from it when it is run in a development environment.

To disable the local installation check, you can set the property `io.xpipe.app.locatorDisableInstallationVersionCheck=true` in the file `app/dev.properties`. This allows it to start up even if there are version mismatches. Some things might not work as expected though. You can also use a local PTB installation instead of the stable release version by setting the property `io.xpipe.app.locatorUsePtbInstallation=true` in the file `app/dev.properties`.

Note that in case the current master branch is ahead of the latest release, it might happen that there are some incompatibilities when loading data from your local XPipe installation.
You should therefore always check out the matching version tag for your local repository and local XPipe installation.
You can find the available version tags at https://github.com/xpipe-io/xpipe/tags.
So for example if you currently have XPipe `25.0` installed, you should run `git reset --hard 25.0` first to properly compile against it.

## Building and Running

You can use the gradle wrapper to build and run the project:
- `gradlew app:run` will run the desktop application. You can set various useful development properties in `app/dev.properties`
- `gradlew clean dist` will create a distributable production version in `dist/build/dist/base` (on macOS in `dist/build/dist/XPipe.app`).

You are also able to properly debug the built production application:
- The `dist/build/dist/base/scripts/xpiped_debug.bat` (Windows) or `dist/build/dist/base/scripts/xpiped_debug.sh` (Linux) script will launch the application in debug mode and with a console attached to it. On macOS, it is located at `dist/build/dist/XPipe.app/Contents/Resources/scripts/xpiped_debug.sh`

## Modularity and IDEs

All XPipe components target [Java 27](https://openjdk.org/projects/jdk/27/) and make full use of the Java Module System (JPMS).
All components are modularized, including all their dependencies.
In case a dependency is (sadly) not modularized yet, module information is manually added using [extra-java-module-info](https://github.com/gradlex-org/extra-java-module-info).
Further, note that as this is a pretty complicated Java project that fully utilizes modularity,
many IDEs still have problems building this project properly.

For example, it might be difficult to build this project in eclipse or vscode as it will complain about missing modules.
The tested and recommended IDE is IntelliJ.
When setting up the project in IntelliJ, make sure that the correct JDK (Java 27)
is selected both for the project and for gradle itself.

## Contributing guide

Especially when starting out, it might be a good idea to start with easy tasks first. Here's a selection of suitable common tasks that are very easy to implement:

### Interacting via the HTTP API

You can create external clients and tools that communicate with the XPipe daemon via its HTTP API.
To get started, see the [OpenAPI spec](https://docs.xpipe.io/api).

### Implementing support for a new editor

All code for handling external editors can be found [here](https://github.com/xpipe-io/xpipe/blob/master/app/src/main/java/io/xpipe/app/editor/). There you will find plenty of working examples that you can use as a base for your own implementation.

### Implementing support for a new terminal

All code for handling external terminals can be found [here](https://github.com/xpipe-io/xpipe/blob/master/app/src/main/java/io/xpipe/app/terminal/). There you will find plenty of working examples that you can use as a base for your own implementation.

### Adding more context menu actions in the file browser

In case you want to implement your own actions for certain file types in the file browser, you can easily do so. You can find most existing actions [here](https://github.com/xpipe-io/xpipe/tree/master/app/src/main/java/io/xpipe/app/browser/menu/impl) and [here](https://github.com/xpipe-io/xpipe/tree/master/app/src/main/java/io/xpipe/app/browser/action/impl) to get some inspiration.
Once you created your custom classes, you have to register them in your module info, just like [here](https://github.com/xpipe-io/xpipe/blob/master/app/src/main/java/module-info.java).

### Implementing custom actions for the connection hub

All actions that you can perform for certain connections in the connection overview tab are implemented using an [Action API](https://github.com/xpipe-io/xpipe/blob/master/app/src/main/java/io/xpipe/app/action/ActionProvider.java). You can find a sample implementation [here](https://github.com/xpipe-io/xpipe/blob/master/app/src/main/java/io/xpipe/app/hub/action/impl/SampleHubLeafProvider.java) and many common action implementations [here](https://github.com/xpipe-io/xpipe/tree/master/app/src/main/java/io/xpipe/app/hub/action/impl).

### Adding more file icons for specific types

You can register file types [here](https://github.com/xpipe-io/xpipe/blob/master/app/src/main/resources/io/xpipe/app/resources/file_list.txt) and add the respective icons [here](https://github.com/xpipe-io/xpipe/tree/master/app/src/main/resources/io/xpipe/app/resources/browser).

The existing file list and icons are taken from the [vscode-icons](https://github.com/vscode-icons/vscode-icons) project. Due to limitations in the file definition list compatibility, some file types might not be listed by their proper extension and are therefore not being applied correctly even though the images and definitions exist already.

### Implementing something else

if you want to work on something that was not listed here, you can still do so of course. You can reach out on the [Discord server](https://discord.gg/8y89vS8cRb) to discuss any development plans and get you started.

### Adding translations

See the [translation guide](/lang) for details.
