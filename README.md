# Pshell

The Quickshell desktop shell for niri, on every machine and in every style.

```
git clone https://github.com/pjwriteserrors/Pshell ~/.config/quickshell/shell
~/.config/quickshell/shell/install.sh --host <profile>
```

`install.sh` installs the packages (Arch, AUR included), the udev rules for
the devices, links the dotfiles and enables the services. Then add
`include "pshell.kdl"` to `~/.config/niri/config.kdl` and remove the old
shell lines `setup.py doctor` points out.

Moving from another machine: [docs/migration.md](docs/migration.md).
See [docs/architecture.md](docs/architecture.md).
