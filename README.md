# Crescode for JetBrains

[日本語](README.ja.md)

Shows your [Crescode](https://github.com/H0td0gd0g/crescode) design beside the code.
One plugin for CLion, PyCharm, IntelliJ IDEA, and the other JetBrains IDEs, 2026.2 or later. Checked with CLion 2026.2 and PyCharm 2026.3.

- Lists files and functions with their status and progress
- Double-click a function, or press Enter, to go to its definition
- Right-click to change a status. It is saved to Crescode, and changes in the browser appear within seconds
- Marks functions that are in the design but not in the code, with a warning if they are "Done"

## Use

1. Start Crescode (a recent version)
2. In the IDE, open Settings > Plugins, choose "Install Plugin from Disk" from the gear menu, and select [`crescode-jetbrains-0.1.1.zip`](https://github.com/CrescodePlugins/crescode-jetbrains/releases/latest)
3. Open your code and click the moon icon on the right edge
4. Choose the project. If you use a password in Crescode, log in first

The choice is remembered for each code project. If you changed the port, set the address in Settings > Tools > Crescode.

## How functions are found

The plugin reads the text of the code, using the file name (`api/auth.py`) and function name (`login`, `User.save`, `User::save`) in the design.
It knows Python, C, C++, JavaScript, TypeScript, Java, C#, Go, Rust, Kotlin, Swift, Ruby, PHP, Lua, Dart, and shell.
In other languages it goes to the first line that has the name.

Functions made by macros or written in unusual ways may not be found.

## Network

The plugin talks only to Crescode on this computer (`localhost` or `127.0.0.1`). Your code is not sent anywhere.
The password is not stored. Only an access token is kept, in the IDE's password storage.

## Develop

Needs JDK 25. Without `-PidePath`, IntelliJ IDEA is downloaded and used.

```sh
./gradlew buildPlugin -PidePath=/opt/clion   # makes the ZIP in build/distributions
./test.sh -PidePath=/opt/clion               # tests against a real Crescode (needs Docker)
./gradlew verifyPlugin -PidePath=/opt/clion -PcheckIdes=/opt/clion,/opt/pycharm   # IDE compatibility
```

## License

[Apache License 2.0](LICENSE)
