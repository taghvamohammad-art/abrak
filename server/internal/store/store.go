// Package store persists model.State as one JSON file with atomic writes.
package store

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"sync"

	"github.com/taghvamohammad-art/abrak/server/internal/model"
)

type Store struct {
	mu    sync.RWMutex
	path  string
	state *model.State
}

// Open loads the state file, creating an empty state if it does not exist.
func Open(path string) (*Store, error) {
	s := &Store{path: path, state: model.NewState()}
	b, err := os.ReadFile(path)
	switch {
	case errors.Is(err, os.ErrNotExist):
		if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
			return nil, err
		}
		return s, s.save()
	case err != nil:
		return nil, err
	}
	st := model.NewState()
	if err := json.Unmarshal(b, st); err != nil {
		return nil, fmt.Errorf("state file %s is corrupt: %w", path, err)
	}
	ensureMaps(st)
	s.state = st
	return s, nil
}

func ensureMaps(st *model.State) {
	n := model.NewState()
	if st.Families == nil {
		st.Families = n.Families
	}
	if st.Parents == nil {
		st.Parents = n.Parents
	}
	if st.Children == nil {
		st.Children = n.Children
	}
	if st.Devices == nil {
		st.Devices = n.Devices
	}
	if st.Pairings == nil {
		st.Pairings = n.Pairings
	}
	if st.Requests == nil {
		st.Requests = n.Requests
	}
	if st.Alerts == nil {
		st.Alerts = n.Alerts
	}
	if st.Messages == nil {
		st.Messages = n.Messages
	}
	if st.Invites == nil {
		st.Invites = n.Invites
	}
	// Servers from before owners existed: the first parent is the owner.
	var first *model.Parent
	for _, p := range st.Parents {
		if p.Owner {
			first = nil
			break
		}
		if first == nil || p.Created.Before(first.Created) {
			first = p
		}
	}
	if first != nil {
		first.Owner = true
	}
}

// View runs fn with read access. fn must not keep references after returning.
func (s *Store) View(fn func(st *model.State) error) error {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return fn(s.state)
}

// Update runs fn with write access and persists the result if fn succeeds.
// If saving fails the in-memory state is reloaded from disk so memory and
// disk never disagree.
func (s *Store) Update(fn func(st *model.State) error) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := fn(s.state); err != nil {
		return err
	}
	if err := s.save(); err != nil {
		if b, rerr := os.ReadFile(s.path); rerr == nil {
			st := model.NewState()
			if json.Unmarshal(b, st) == nil {
				ensureMaps(st)
				s.state = st
			}
		}
		return fmt.Errorf("saving state: %w", err)
	}
	return nil
}

func (s *Store) save() error {
	b, err := json.Marshal(s.state)
	if err != nil {
		return err
	}
	tmp := s.path + ".tmp"
	f, err := os.OpenFile(tmp, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o600)
	if err != nil {
		return err
	}
	if _, err := f.Write(b); err != nil {
		f.Close()
		return err
	}
	if err := f.Sync(); err != nil {
		f.Close()
		return err
	}
	if err := f.Close(); err != nil {
		return err
	}
	return os.Rename(tmp, s.path)
}
