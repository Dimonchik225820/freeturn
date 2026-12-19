// Package clientscli - команды `server clients ...`: управление клиентами из консоли и по SSH.
// Команды меняют clients.json (его подхватывает работающий сервер) и не трогают файл учёта.
package clientscli

import (
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"path/filepath"
	"strings"
	"text/tabwriter"
	"time"

	"github.com/samosvalishe/free-turn-proxy/internal/access"
	"github.com/samosvalishe/free-turn-proxy/internal/clientsdb"
)

const usage = `Usage: server clients <command> [args]

Commands:
  list [--json]                      список клиентов
  show <id> [--json]                 подробности о клиенте
  add [<id>] [comment] [flags]       добавить клиента (без id - сгенерировать)
  set <id> [flags]                   изменить параметры клиента
  extend <id> <days> [--json]        продлить подписку на N суток
  enable <id> | disable <id>         разрешить / заблокировать доступ
  reset-usage <id>                   обнулить счётчик трафика
  reset-devices <id>                 снять привязки устройств
  remove <id>                        удалить клиента
  token                              сгенерировать токен для REST API

Flags for add/set:
  --name NAME        имя клиента
  --comment TEXT     комментарий
  --days N           (add) подписка на N суток с текущего момента
  --expires WHEN     окончание подписки (RFC 3339) или «never»
  --traffic SIZE     лимит трафика: 50GB, 500MB, unlimited
  --reset PERIOD     обнуление счётчика: daily, weekly, monthly, none
  --devices N        лимит устройств (0 - без лимита)
  --bind             закрепить за клиентом первые N устройств (иначе - одновременные)
  --json             вывод в JSON
`

// Env - окружение команды.
type Env struct {
	ClientsFile string
	// UsageFile - файл учёта трафика (только чтение); пустой - рядом с clients.json.
	UsageFile string
	Now       func() time.Time
}

func (e Env) usageFile() string {
	if e.UsageFile != "" {
		return e.UsageFile
	}
	return DefaultUsageFile(e.ClientsFile)
}

// DefaultUsageFile возвращает путь файла учёта по умолчанию: <clients>.usage.json рядом с базой.
func DefaultUsageFile(clientsFile string) string {
	base := strings.TrimSuffix(filepath.Base(clientsFile), filepath.Ext(clientsFile))
	return filepath.Join(filepath.Dir(clientsFile), base+".usage.json")
}

type command struct {
	env   Env
	admin *access.Admin
	out   io.Writer
	json  bool
}

// Run выполняет команду и возвращает код выхода процесса.
func Run(args []string, env Env, stdout, stderr io.Writer) int {
	if len(args) == 0 || args[0] == "-h" || args[0] == "--help" || args[0] == "help" {
		_, _ = io.WriteString(stderr, usage)
		return 2
	}
	if args[0] == "token" {
		return runToken(stdout, stderr)
	}

	db, err := clientsdb.New(env.ClientsFile)
	if err != nil {
		_, _ = fmt.Fprintf(stderr, "Failed to open %s: %v\n", env.ClientsFile, err)
		return 1
	}
	mgr, err := access.NewManager(db, access.NewUsageStore(env.usageFile()), access.Options{Now: env.Now})
	if err != nil {
		_, _ = fmt.Fprintf(stderr, "Failed to read usage: %v\n", err)
		return 1
	}
	c := &command{env: env, admin: access.NewAdmin(db, mgr), out: stdout}

	if err = c.dispatch(args[0], args[1:]); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return 0
		}
		c.fail(stderr, err)
		return 1
	}
	return 0
}

func runToken(stdout, stderr io.Writer) int {
	id, err := access.NewClientID()
	if err != nil {
		_, _ = fmt.Fprintln(stderr, err)
		return 1
	}
	id2, err := access.NewClientID()
	if err != nil {
		_, _ = fmt.Fprintln(stderr, err)
		return 1
	}
	_, _ = fmt.Fprintln(stdout, id+id2) // 64 hex-символов = 256 бит
	return 0
}

func (c *command) fail(stderr io.Writer, err error) {
	if c.json {
		body := map[string]any{"error": map[string]string{"code": errorCode(err), "message": err.Error()}}
		_ = json.NewEncoder(stderr).Encode(body)
		return
	}
	_, _ = fmt.Fprintf(stderr, "Error: %v\n", err)
}

func errorCode(err error) string {
	switch {
	case errors.Is(err, clientsdb.ErrNotFound):
		return "not_found"
	case errors.Is(err, clientsdb.ErrExists):
		return "already_exists"
	case errors.Is(err, clientsdb.ErrInvalid):
		return "invalid_request"
	default:
		return "internal"
	}
}

func (c *command) dispatch(name string, args []string) error {
	switch name {
	case "list":
		return c.list(args)
	case "show":
		return c.withID(name, args, func(id string) (access.ClientView, error) { return c.admin.Get(id) })
	case "add":
		return c.add(args)
	case "set":
		return c.set(args)
	case "extend":
		return c.extend(args)
	case "enable", "disable":
		disabled := name == "disable"
		return c.withID(name, args, func(id string) (access.ClientView, error) {
			return c.admin.Update(id, access.Patch{Disabled: &disabled})
		})
	case "reset-usage":
		return c.withID(name, args, c.admin.ResetUsage)
	case "reset-devices":
		return c.withID(name, args, c.admin.ResetDevices)
	case "remove":
		return c.remove(args)
	default:
		return fmt.Errorf("%w: unknown command %q", clientsdb.ErrInvalid, name)
	}
}

// parse разбирает флаги вперемешку с позиционными аргументами.
func parse(fs *flag.FlagSet, args []string) ([]string, error) {
	var positional []string
	for {
		if err := fs.Parse(args); err != nil {
			return nil, err
		}
		if fs.NArg() == 0 {
			return positional, nil
		}
		positional = append(positional, fs.Arg(0))
		args = fs.Args()[1:]
	}
}

func (c *command) newFlagSet(name string) *flag.FlagSet {
	fs := flag.NewFlagSet(name, flag.ContinueOnError)
	fs.SetOutput(io.Discard)
	fs.BoolVar(&c.json, "json", false, "")
	return fs
}

func invalid(format string, args ...any) error {
	return fmt.Errorf("%w: %s", clientsdb.ErrInvalid, fmt.Sprintf(format, args...))
}

func (c *command) list(args []string) error {
	fs := c.newFlagSet("list")
	pos, err := parse(fs, args)
	if err != nil {
		return invalid("%v", err)
	}
	if len(pos) != 0 {
		return invalid("list takes no arguments")
	}
	views := c.admin.List()
	if c.json {
		return c.writeJSON(map[string]any{"clients": views})
	}
	fmt.Fprintf(c.out, "Found %d clients in %s:\n", len(views), c.env.ClientsFile)
	if len(views) == 0 {
		return nil
	}
	tw := tabwriter.NewWriter(c.out, 0, 4, 2, ' ', 0)
	_, _ = fmt.Fprintln(tw, "ID\tNAME\tSTATUS\tEXPIRES\tTRAFFIC\tDEVICES")
	for _, v := range views {
		_, _ = fmt.Fprintf(tw, "%s\t%s\t%s\t%s\t%s\t%s\n", v.ID, dash(v.Name), v.Status, expiry(v), traffic(v), devices(v))
	}
	return tw.Flush()
}

func (c *command) withID(name string, args []string, op func(id string) (access.ClientView, error)) error {
	fs := c.newFlagSet(name)
	pos, err := parse(fs, args)
	if err != nil {
		return invalid("%v", err)
	}
	if len(pos) != 1 {
		return invalid("usage: server clients %s <id>", name)
	}
	view, err := op(pos[0])
	if err != nil {
		return err
	}
	return c.printView(view)
}

type editFlags struct {
	name, comment, days, expires, traffic, reset string
	devices                                      int
	bind                                         bool
}

func (c *command) editFlagSet(name string, f *editFlags, withDays bool) *flag.FlagSet {
	fs := c.newFlagSet(name)
	fs.StringVar(&f.name, "name", "", "")
	fs.StringVar(&f.comment, "comment", "", "")
	fs.StringVar(&f.expires, "expires", "", "")
	fs.StringVar(&f.traffic, "traffic", "", "")
	fs.StringVar(&f.reset, "reset", "", "")
	fs.IntVar(&f.devices, "devices", 0, "")
	fs.BoolVar(&f.bind, "bind", false, "")
	if withDays {
		fs.StringVar(&f.days, "days", "", "")
	}
	return fs
}

// patch превращает заданные флаги в Patch: незаданные поля остаются нетронутыми.
func (c *command) patch(fs *flag.FlagSet, f editFlags) (access.Patch, error) {
	var p access.Patch
	var err error
	fs.Visit(func(fl *flag.Flag) {
		if err != nil {
			return
		}
		switch fl.Name {
		case "name":
			p.Name = &f.name
		case "comment":
			p.Comment = &f.comment
		case "days":
			var days int
			if _, scanErr := fmt.Sscanf(f.days, "%d", &days); scanErr != nil || days <= 0 {
				err = invalid("--days must be a positive number")
				return
			}
			until := c.now().AddDate(0, 0, days).UTC().Format(time.RFC3339)
			p.ExpiresAt = &until
		case "expires":
			v := f.expires
			if strings.EqualFold(v, "never") {
				v = ""
			}
			p.ExpiresAt = &v
		case "traffic":
			var limit uint64
			if limit, err = ParseSize(f.traffic); err != nil {
				err = invalid("--traffic: %v", err)
				return
			}
			p.TrafficLimit = &limit
		case "reset":
			period := clientsdb.ResetPeriod(strings.ToLower(f.reset))
			if period == "none" {
				period = clientsdb.ResetNever
			}
			p.ResetPeriod = &period
		case "devices":
			p.MaxDevices = &f.devices
		case "bind":
			p.BindDevices = &f.bind
		}
	})
	return p, err
}

func (c *command) now() time.Time {
	if c.env.Now != nil {
		return c.env.Now()
	}
	return time.Now()
}

func (c *command) add(args []string) error {
	var f editFlags
	fs := c.editFlagSet("add", &f, true)
	pos, err := parse(fs, args)
	if err != nil {
		return invalid("%v", err)
	}
	if len(pos) > 2 {
		return invalid("usage: server clients add [<id>] [comment] [flags]")
	}
	patch, err := c.patch(fs, f)
	if err != nil {
		return err
	}
	var id string
	if len(pos) > 0 {
		id = pos[0]
	}
	if len(pos) > 1 {
		patch.Comment = &pos[1]
	}
	view, err := c.admin.Create(id, patch)
	if err != nil {
		return err
	}
	if !c.json {
		fmt.Fprintf(c.out, "Client %s added successfully to %s\n", view.ID, c.env.ClientsFile)
	}
	return c.printView(view)
}

func (c *command) set(args []string) error {
	var f editFlags
	fs := c.editFlagSet("set", &f, false)
	pos, err := parse(fs, args)
	if err != nil {
		return invalid("%v", err)
	}
	if len(pos) != 1 {
		return invalid("usage: server clients set <id> [flags]")
	}
	patch, err := c.patch(fs, f)
	if err != nil {
		return err
	}
	view, err := c.admin.Update(pos[0], patch)
	if err != nil {
		return err
	}
	return c.printView(view)
}

func (c *command) extend(args []string) error {
	fs := c.newFlagSet("extend")
	pos, err := parse(fs, args)
	if err != nil {
		return invalid("%v", err)
	}
	var days int
	if len(pos) != 2 {
		return invalid("usage: server clients extend <id> <days>")
	}
	if _, err = fmt.Sscanf(pos[1], "%d", &days); err != nil {
		return invalid("days must be a number")
	}
	view, err := c.admin.Update(pos[0], access.Patch{ExtendDays: &days})
	if err != nil {
		return err
	}
	return c.printView(view)
}

func (c *command) remove(args []string) error {
	fs := c.newFlagSet("remove")
	pos, err := parse(fs, args)
	if err != nil {
		return invalid("%v", err)
	}
	if len(pos) != 1 {
		return invalid("usage: server clients remove <id>")
	}
	if err = c.admin.Delete(pos[0]); err != nil {
		return err
	}
	if c.json {
		return c.writeJSON(map[string]string{"removed": pos[0]})
	}
	fmt.Fprintf(c.out, "Client %s removed successfully from %s\n", pos[0], c.env.ClientsFile)
	return nil
}

func (c *command) writeJSON(v any) error {
	enc := json.NewEncoder(c.out)
	enc.SetIndent("", "  ")
	return enc.Encode(v)
}

func (c *command) printView(v access.ClientView) error {
	if c.json {
		return c.writeJSON(v)
	}
	tw := tabwriter.NewWriter(c.out, 0, 4, 2, ' ', 0)
	row := func(k, val string) { _, _ = fmt.Fprintf(tw, "%s:\t%s\n", k, val) }
	row("ID", v.ID)
	row("Name", dash(v.Name))
	row("Comment", dash(v.Comment))
	row("Status", string(v.Status))
	row("Expires", expiry(v))
	row("Traffic", traffic(v))
	if v.NextReset != nil {
		row("Resets", fmt.Sprintf("%s (%s)", v.NextReset.Format(time.RFC3339), v.ResetPeriod))
	}
	row("Devices", devices(v))
	row("Sessions", fmt.Sprintf("%d", v.ActiveSessions))
	if v.LastSeen != nil {
		row("Last seen", v.LastSeen.Format(time.RFC3339))
	}
	return tw.Flush()
}

func dash(s string) string {
	if s == "" {
		return "-"
	}
	return s
}

func expiry(v access.ClientView) string {
	if v.ExpiresAt == nil {
		return "never"
	}
	return fmt.Sprintf("%s (%dd left)", v.ExpiresAt.Format("2006-01-02"), *v.DaysLeft)
}

func traffic(v access.ClientView) string {
	if v.TrafficLimit == 0 {
		return FormatSize(v.TrafficUsed) + " / unlimited"
	}
	return FormatSize(v.TrafficUsed) + " / " + FormatSize(v.TrafficLimit)
}

func devices(v access.ClientView) string {
	if v.MaxDevices == 0 {
		return fmt.Sprintf("%d / unlimited", v.ActiveDevices)
	}
	mode := "active"
	if v.BindDevices {
		mode = "bound"
	}
	return fmt.Sprintf("%d / %d (%s)", v.ActiveDevices, v.MaxDevices, mode)
}
