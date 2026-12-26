// terminate.cpp: what ends the program after an exception nobody caught.
// libstdc++'s own handler prints the exception's name, and brings a demangler and stdio into the library for it. Defining the
// pointer here keeps the linker from taking the file that has both. Only for the static libstdc++ of the Linux build.
#include <cstdlib>
#include <exception>

namespace __cxxabiv1 {

extern std::terminate_handler __terminate_handler;
std::terminate_handler __terminate_handler = std::abort;

}  // namespace __cxxabiv1
