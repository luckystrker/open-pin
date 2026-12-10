cmake_minimum_required(VERSION 3.16)

# One product version for the app, the firmware and the release tag. Set
# PROJECT_VER before project() so the ESP-IDF app descriptor and the BLE DIS
# firmware revision report exactly the value the release was tagged with.
file(STRINGS "${CMAKE_CURRENT_LIST_DIR}/../VERSION" OPENPIN_VERSION LIMIT_COUNT 1)
string(STRIP "${OPENPIN_VERSION}" OPENPIN_VERSION)
if(NOT OPENPIN_VERSION MATCHES "^[0-9]+\\.[0-9]+\\.[0-9]+$")
    message(FATAL_ERROR "open-pin VERSION must contain one X.Y.Z value, found '${OPENPIN_VERSION}'")
endif()
# Reconfigure when the shared version changes, not only when this file does.
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${CMAKE_CURRENT_LIST_DIR}/../VERSION")
set(PROJECT_VER "${OPENPIN_VERSION}")

# The transport-abstracted core is a normal ESP-IDF component so that both the
# firmware and the host tests build the exact same sources.
set(EXTRA_COMPONENT_DIRS "${CMAKE_CURRENT_LIST_DIR}/core")

include($ENV{IDF_PATH}/tools/cmake/project.cmake)

project(openpin_v2)
