#!/usr/bin/env python3
"""maplib.to_namesets (maplib.py namesets): converting some builds never changes another
build's map. A name set file is shared by every build with that name set, so it is written
from all of them, and a point one of them lacks stays missing there."""
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import maplib  # noqa: E402

FILES = ['/system/app/Test.odex']
GO = {'method': 'go', 'params': [], 'ret': 'void', 'static': False}


class ToNameSets(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.maps = os.path.join(self.tmp.name, 'maps')

    def tearDown(self):
        self.tmp.cleanup()

    def build(self, rel, car, apps=None):
        d = os.path.join(self.maps, rel)
        os.makedirs(d)
        car = dict({'apps': ['test'], 'app_files': {'test': {'package': 'x', 'files': FILES}}, 'missing': {}}, **car)
        maplib.dump(car, os.path.join(d, 'car.json'))
        for a, es in (apps or {}).items():
            maplib.dump(es, os.path.join(d, a + '.json'))
        return d

    def names(self, points):
        os.makedirs(os.path.join(self.maps, 'names', 'test'))
        maplib.dump({'app': 'test', 'name_set': 'ns1', 'files': FILES, 'points': points}, maplib.names_file(self.maps, 'test', 'ns1'))

    def points(self, d):
        return maplib.load(d, self.maps)[1]['test']

    def test_converting_one_build_keeps_the_others_points(self):
        # x already reads the shared file and has test.A.go; y, converted alone, doesn't have it
        self.names({'test.A': {'class': 'x.A'}, 'test.A.go': GO})
        x = self.build('k/x/usa/1', {'namesets': {'test': 'ns1'}, 'sig': {}})
        y = self.build('k/y/usa/1', {'missing': {'test.A.go': '0 methods match in x.A'}}, {'test': {'test.A': {'class': 'x.A'}}})
        before = {d: self.points(d) for d in (x, y)}
        done, problems = maplib.to_namesets({y: {'test': 'ns1'}}, self.maps)
        self.assertEqual(problems, [])
        self.assertIn(os.path.normpath(y), done)
        for d in (x, y):
            self.assertEqual(self.points(d), before[d], d)
        self.assertEqual(json.load(open(os.path.join(y, 'car.json')))['missing'], {'test.A.go': '0 methods match in x.A'})

    def test_a_point_one_build_lacks_stays_missing_there(self):
        # two builds converted together: z has no entry and no "missing" line for test.A.go
        w = self.build('k/w/usa/1', {}, {'test': {'test.A': {'class': 'x.A'}, 'test.A.go': GO}})
        z = self.build('k/z/usa/1', {}, {'test': {'test.A': {'class': 'x.A'}}})
        before = {d: self.points(d) for d in (w, z)}
        done, problems = maplib.to_namesets({w: {'test': 'ns1'}, z: {'test': 'ns1'}}, self.maps)
        self.assertEqual(problems, [])
        for d in (w, z):
            self.assertEqual(self.points(d), before[d], d)
        self.assertIn('test.A.go', json.load(open(os.path.join(z, 'car.json')))['missing'])

    def test_disagreeing_names_write_nothing(self):
        self.names({'test.A': {'class': 'x.A'}, 'test.A.go': GO})
        self.build('k/x/usa/1', {'namesets': {'test': 'ns1'}, 'sig': {}})
        y = self.build('k/y/usa/1', {}, {'test': {'test.A': {'class': 'x.Other'}, 'test.A.go': GO}})
        done, problems = maplib.to_namesets({y: {'test': 'ns1'}}, self.maps)
        self.assertEqual(done, [])
        self.assertTrue(any('test.A' in p for p in problems), problems)
        self.assertTrue(os.path.isfile(os.path.join(y, 'test.json')))


if __name__ == '__main__':
    unittest.main()
