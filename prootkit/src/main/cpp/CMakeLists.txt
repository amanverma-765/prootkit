cmake_minimum_required(VERSION 3.22.1)
project(proot_pty C)

add_library(proot_pty SHARED proot_pty.c)
target_compile_options(proot_pty PRIVATE -Wall -Wextra -Werror)
target_link_options(proot_pty PRIVATE
    -Wl,-z,max-page-size=16384
    -Wl,-z,common-page-size=16384
)
find_library(log-lib log)
target_link_libraries(proot_pty ${log-lib})
