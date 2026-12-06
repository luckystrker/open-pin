cmake_minimum_required(VERSION 3.16)

# The transport-abstracted core is a normal ESP-IDF component so that both the
# firmware and the host tests build the exact same sources.
set(EXTRA_COMPONENT_DIRS "${CMAKE_CURRENT_LIST_DIR}/core")

include($ENV{IDF_PATH}/tools/cmake/project.cmake)

project(openpin_v2)
