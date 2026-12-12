# Native on-device build, run from this directory: cd termux && make build
#
# The Docker build lives in the Makefile one level up. This one needs no
# Docker; everything runs in Termux on the phone.

ROOT := $(abspath $(CURDIR)/..)

APP      := oldlichess
FREE     ?= 1
APP_ID   := com.oldlichess$(if $(filter 1,$(FREE)),.free)
OUT_DIR  := $(ROOT)/dist
APK      := $(OUT_DIR)/$(APP).apk

SDK          ?= $(HOME)/android-sdk
JDK          := $(firstword $(wildcard $(PREFIX)/lib/jvm/java-17-openjdk) $(wildcard $(PREFIX)/lib/jvm/*17*))
SDKMANAGER   := $(SDK)/cmdline-tools/latest/bin/sdkmanager
CMDLINE_URL  := https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
CMDLINE_SHA256 ?= 2d2d50857e4eb553af5a6dc3ad507a17adf43d115264b1afc116f95c92e5e258
TMP          := $(or $(TMPDIR),$(PREFIX)/tmp)
TERMUX_PROPS := $(HOME)/.termux/termux.properties
PLATFORM     := android-32
BUILD_TOOLS  := 32.0.0

# tsc already writes to build/, so the APK goes to dist/
WEB_ASSETS   := $(ROOT)/android/app/src/main/assets/public/index.html
WEB_SOURCES  := $(shell find $(ROOT)/src -type f 2>/dev/null) \
                $(wildcard $(ROOT)/rollup.config.js $(ROOT)/tsconfig.json \
                           $(ROOT)/appconfig.prod.json $(ROOT)/capacitor.config.ts)
APP_SOURCES  := $(shell find $(ROOT)/android/app/src -type f -not -path '*/assets/public/*' 2>/dev/null) \
                $(wildcard $(ROOT)/android/app/build.gradle $(ROOT)/android/build.gradle \
                           $(ROOT)/android/variables.gradle $(ROOT)/android/settings.gradle \
                           $(ROOT)/android/gradle.properties)

NODE_MODULES := $(ROOT)/node_modules
NDK_STAMP    := $(ROOT)/node_modules/.ndk-stripped

REQUIRED := package.json rollup.config.js tsconfig.json capacitor.config.ts \
            src/main.ts android/gradlew android/app/build.gradle scripts/strip-ndk.js

# aapt2 from the SDK is a linux-x86_64 binary, so point AGP at the Termux one
GRADLE := cd $(ROOT)/android && JAVA_HOME=$(JDK) ANDROID_HOME=$(SDK) sh ./gradlew --no-daemon \
          -Dorg.gradle.jvmargs="-Xmx1536m" \
          -Pandroid.aapt2FromMavenOverride=$(PREFIX)/bin/aapt2

.DEFAULT_GOAL := help
.PHONY: help setup check check-tree deps web build install reinstall run uninstall logs clean allow-external-apps

help: ## Show these targets
	@echo "$(APP): native Termux build of $(ROOT)"
	@echo
	@awk '/^[a-zA-Z0-9_.-]+:.*## / { \
		t = $$0; sub(/:.*/, "", t); d = $$0; sub(/.*## /, "", d); printf "  %-16s %s\n", t, d }' \
		$(MAKEFILE_LIST)

setup: ## Install node, the JDK, aapt2 and the Android SDK packages
	pkg install -y nodejs-lts openjdk-17 aapt2 curl unzip git
	@if [ ! -x $(SDKMANAGER) ]; then \
		mkdir -p $(SDK)/cmdline-tools $(TMP) && \
		curl -fL --retry 3 -o $(TMP)/cmdline-tools.zip $(CMDLINE_URL) && \
		echo "$(CMDLINE_SHA256)  $(TMP)/cmdline-tools.zip" | sha256sum -c - && \
		rm -rf $(SDK)/cmdline-tools/latest $(SDK)/cmdline-tools/cmdline-tools && \
		unzip -q $(TMP)/cmdline-tools.zip -d $(SDK)/cmdline-tools && \
		mv $(SDK)/cmdline-tools/cmdline-tools $(SDK)/cmdline-tools/latest && \
		rm $(TMP)/cmdline-tools.zip; \
	fi
	@jdk=$$(ls -d $(PREFIX)/lib/jvm/java-17-openjdk $(PREFIX)/lib/jvm/*17* 2>/dev/null | head -n 1); \
	yes | JAVA_HOME=$$jdk sh $(SDKMANAGER) --sdk_root=$(SDK) --licenses > /dev/null; \
	JAVA_HOME=$$jdk sh $(SDKMANAGER) --sdk_root=$(SDK) "platforms;$(PLATFORM)" "build-tools;$(BUILD_TOOLS)"

check-tree:
	@missing=""; for f in $(REQUIRED); do test -e "$(ROOT)/$$f" || missing="$$missing $$f"; done; \
	if [ -n "$$missing" ]; then \
		echo "$(ROOT) is not a complete lichobile checkout. Missing:$$missing"; \
		echo; \
		echo "Unpack the change set over a clone of the repository, not on its own."; \
		exit 1; \
	fi

check: check-tree ## Check the sources, node, the JDK, aapt2 and the Android SDK
	@command -v node > /dev/null || { echo "node is missing. Run: make setup"; exit 1; }
	@test -n "$(JDK)" && test -x "$(JDK)/bin/java" || { echo "No JDK 17 under $(PREFIX)/lib/jvm. Run: make setup"; exit 1; }
	@test -x $(PREFIX)/bin/aapt2 || { echo "aapt2 is missing. Run: make setup"; exit 1; }
	@test -d $(SDK)/platforms/$(PLATFORM) && test -d $(SDK)/build-tools/$(BUILD_TOOLS) || { echo "The Android SDK in $(SDK) is incomplete. Run: make setup"; exit 1; }
	@case "$(ROOT)" in /storage/*|/sdcard/*) \
		echo "warning: $(ROOT) is on shared storage, which is slow and cannot run scripts. Build under ~ instead.";; esac
	@echo "node $$(node -v), JDK $(JDK), SDK $(SDK), aapt2 $(PREFIX)/bin/aapt2"

# keyed on the lockfile, which is what npm ci reads; package.json is left out
# because patch-nonfree rewrites it on every FREE=1 build
$(NODE_MODULES): $(ROOT)/package-lock.json
	@$(MAKE) --no-print-directory check-tree
	cd $(ROOT) && npm ci
	@touch $@

$(NDK_STAMP): $(NODE_MODULES) $(ROOT)/scripts/strip-ndk.js
	cd $(ROOT) && node scripts/strip-ndk.js
	@touch $@

deps: $(NDK_STAMP) ## Install the npm packages and remove the ndk-build hooks

$(ROOT)/android/local.properties:
	echo "sdk.dir=$(SDK)" > $@

$(WEB_ASSETS): $(WEB_SOURCES) $(NDK_STAMP)
	@if [ "$(FREE)" = "1" ]; then \
		echo "Removing the Firebase dependency. This edits tracked files; git checkout . reverts it."; \
		cd $(ROOT) && PATCH_NONFREE_FORCE=1 npm run patch-nonfree; \
	fi
	@# npm run build fans rollup, stylus and the date locales out with
	@# concurrently, which gets the whole build OOM-killed on a phone.
	@# Same steps, one at a time.
	cd $(ROOT) && npm run clean
	cd $(ROOT) && npm run compile
	cd $(ROOT) && APP_MODE=release APP_CONFIG=prod node scripts/inject-conf
	cd $(ROOT) && npm run compile-date-locales
	cd $(ROOT) && npm run styles
	cd $(ROOT) && npx rollup -c
	cd $(ROOT) && npx cap copy
	cd $(ROOT) && npx cap update android

web: $(WEB_ASSETS) ## Build only the web app and sync it into the Android project

$(APK): $(WEB_ASSETS) $(APP_SOURCES) $(ROOT)/android/local.properties
	@$(MAKE) --no-print-directory check
	$(GRADLE) assembleDebug
	mkdir -p $(OUT_DIR)
	cp $(ROOT)/android/app/build/outputs/apk/debug/app-debug.apk $@

build: $(APK) ## Build the web app and the debug APK on the phone
	@echo "APK -> $(APK)"

allow-external-apps:
	@mkdir -p $(dir $(TERMUX_PROPS))
	@if ! grep -qE '^[[:space:]]*allow-external-apps[[:space:]]*=[[:space:]]*true' $(TERMUX_PROPS) 2>/dev/null; then \
		touch $(TERMUX_PROPS); \
		sed -i '/^[[:space:]#]*allow-external-apps/d' $(TERMUX_PROPS); \
		echo 'allow-external-apps=true' >> $(TERMUX_PROPS); \
		termux-reload-settings; \
		echo "Set allow-external-apps=true in $(TERMUX_PROPS)"; \
	fi

install: $(APK) allow-external-apps ## Open the APK in the package installer (keeps app data)
	termux-open --view --content-type application/vnd.android.package-archive $(APK)

reinstall: $(APK) allow-external-apps ## Uninstall (wiping app data), then install
	am start -a android.intent.action.DELETE -d package:$(APP_ID) > /dev/null
	@printf 'Confirm the uninstall on screen, then press Enter: '; read _
	termux-open --view --content-type application/vnd.android.package-archive $(APK)

run: ## Start the app
	am start -n $(APP_ID)/com.oldlichess.MainActivity

uninstall: ## Uninstall the app
	am start -a android.intent.action.DELETE -d package:$(APP_ID)

logs: ## Show app logs (needs adb)
	@echo "Logs need adb, which Termux cannot use for its own phone. Run make logs on a computer with the phone connected."

clean: ## Remove build outputs (node_modules is kept)
	rm -rf $(OUT_DIR) $(ROOT)/build $(ROOT)/android/build $(ROOT)/android/app/build $(ROOT)/android/.gradle
	rm -rf $(ROOT)/android/app/src/main/assets/public $(ROOT)/ios/App/App/public
	rm -f $(ROOT)/www/*.js $(ROOT)/www/*.js.map $(ROOT)/www/index.html $(ROOT)/stats.html
	rm -rf $(ROOT)/www/css/compiled $(ROOT)/www/i18n/date
