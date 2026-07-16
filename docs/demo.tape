Output docs/demo.gif
Set FontSize 16
Set Width 1000
Set Height 500

Type "./run-server.sh &" Enter
Sleep 2s
Type "./run-cli.sh" Enter
Sleep 1s
Type "SET user:1 yashas EX 3600" Enter
Sleep 1s
Type "GET user:1" Enter
Sleep 1s
Type "INCR visits" Enter
Sleep 1s
Type "INCR visits" Enter
Sleep 1s
Type "TTL user:1" Enter
Sleep 2s
