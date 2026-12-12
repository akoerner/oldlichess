IMAGE   := oldlichess-builder
OUT_DIR := $(CURDIR)/dist
APP     := oldlichess
APP_ID  := com.oldlichess.free

FREE            ?= 1
API_ENDPOINT    ?= https://lichess.org
SOCKET_ENDPOINT ?= wss://socket.lichess.org
PLATFORM        ?= linux/amd64

ifneq ($(FREE),1)
APP_ID := com.oldlichess
endif

REQUIRED := package.json rollup.config.js tsconfig.json capacitor.config.ts \
            src/main.ts android/gradlew android/app/build.gradle Dockerfile

.PHONY: check-tree build install reinstall run uninstall shell logs clean package

check-tree:
	@missing=""; for f in $(REQUIRED); do test -e "$$f" || missing="$$missing $$f"; done; \
	if [ -n "$$missing" ]; then \
		echo "This is not a complete lichobile checkout. Missing:$$missing"; \
		echo; \
		echo "Unpack the change set over a clone of the repository, not on its own."; \
		exit 1; \
	fi

build: check-tree
	mkdir -p $(OUT_DIR)
	docker build --platform $(PLATFORM) -t $(IMAGE) \
		--build-arg FREE=$(FREE) \
		--build-arg API_ENDPOINT=$(API_ENDPOINT) \
		--build-arg SOCKET_ENDPOINT=$(SOCKET_ENDPOINT) .
	docker run --rm --platform $(PLATFORM) \
		-u $$(id -u):$$(id -g) \
		-e APK_NAME=$(APP).apk \
		-v $(OUT_DIR):/out $(IMAGE)
	@echo "APK -> $(OUT_DIR)/$(APP).apk"

install:
	adb uninstall $(APP_ID) 2>/dev/null || true
	adb install $(OUT_DIR)/$(APP).apk

reinstall: install

run:
	adb shell am start -n $(APP_ID)/com.oldlichess.MainActivity

uninstall:
	adb uninstall $(APP_ID)

logs:
	@pid=$$(adb shell pidof -s $(APP_ID) | tr -d '\r'); \
	if [ -z "$$pid" ]; then echo "The app is not running. Start it with: make run"; exit 1; fi; \
	adb logcat --pid=$$pid

shell:
	docker run --rm -it --platform $(PLATFORM) -v $(OUT_DIR):/out $(IMAGE) bash

clean:
	rm -rf $(OUT_DIR)
	docker rmi -f $(IMAGE) 2>/dev/null || true

PACKAGE ?= ../$(notdir $(CURDIR)).tar.gz

PACKAGE_EXCLUDE := \
	--exclude=./.git \
	--exclude=./.bin \
	--exclude=./.build \
	--exclude=./.venv \
	--exclude=./dist \
	--exclude=./build \
	--exclude=./node_modules \
	--exclude=__pycache__ \
	--exclude=*.pyc \
	--exclude=*.tar.gz

package:
	tar $(PACKAGE_EXCLUDE) -czf $(PACKAGE) .
