FROM node:22-bookworm

ARG CMDLINE_TOOLS=11076708
ARG ANDROID_PLATFORM=android-32
ARG BUILD_TOOLS=32.0.0
ARG NDK=23.1.7779620

ENV ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    GRADLE_USER_HOME=/opt/gradle \
    GRADLE_OPTS="-Dorg.gradle.daemon=false -Dorg.gradle.jvmargs=-Xmx3g"
ENV PATH=$PATH:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools

RUN apt-get update \
 && apt-get install -y --no-install-recommends openjdk-17-jdk-headless unzip \
 && rm -rf /var/lib/apt/lists/*

RUN mkdir -p $ANDROID_HOME/cmdline-tools \
 && curl -fsSL -o /tmp/tools.zip \
      https://dl.google.com/android/repository/commandlinetools-linux-${CMDLINE_TOOLS}_latest.zip \
 && unzip -q /tmp/tools.zip -d $ANDROID_HOME/cmdline-tools \
 && mv $ANDROID_HOME/cmdline-tools/cmdline-tools $ANDROID_HOME/cmdline-tools/latest \
 && rm /tmp/tools.zip \
 && yes | sdkmanager --licenses > /dev/null \
 && sdkmanager --install \
      "platform-tools" \
      "platforms;${ANDROID_PLATFORM}" \
      "build-tools;${BUILD_TOOLS}" \
      "ndk;${NDK}" > /dev/null

WORKDIR /app

# the lockfile pins mithril to git+ssh, which has no credentials in here
RUN git config --global url."https://github.com/".insteadOf "ssh://git@github.com/"

COPY package.json package-lock.json .npmrc ./
RUN npm ci --no-audit --no-fund

# evaluate.cpp embeds the default net with incbin, so the file has to sit in
# stockfish/src before ndk-build runs
RUN cd node_modules/capacitor-stockfish/stockfish/src && make net

# android/ changes far less often than src/, so this layer holds the gradle
# distribution, the maven artifacts and the compiled stockfish objects. it runs
# without web assets, which the apk does not need in order to link; the real
# build below reuses everything and only repackages
COPY android ./android
RUN chmod +x android/gradlew \
 && (cd android && ./gradlew assembleDebug) \
 || echo "prefetch failed, the build below will redo it"

COPY . .

ARG API_ENDPOINT=https://lichess.org
ARG SOCKET_ENDPOINT=wss://socket.lichess.org
ARG APP_MODE=release
ARG FREE=1

RUN printf '{\n  "apiEndPoint": "%s",\n  "socketEndPoint": "%s"\n}\n' \
      "$API_ENDPOINT" "$SOCKET_ENDPOINT" > appconfig.prod.json \
 && if [ "$FREE" = "1" ]; then PATCH_NONFREE_FORCE=1 npm run patch-nonfree; fi

RUN APP_MODE=$APP_MODE APP_CONFIG=prod npm run build \
 && npx cap update android

# the rename left the old java package behind in any tree unpacked over the original
RUN rm -rf android/app/src/main/java/org

RUN cd android && ./gradlew assembleDebug

ENV APK_NAME=oldlichess.apk
CMD ["sh", "-c", "cp android/app/build/outputs/apk/debug/app-debug.apk /out/$APK_NAME"]
