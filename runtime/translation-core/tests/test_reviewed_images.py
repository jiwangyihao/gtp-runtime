"""Behavioral checks for pinned artwork and fail-closed preview compilation."""
import hashlib
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest
from PIL import Image
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import reviewed_images


class ReviewedImageTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        for name, color in [('original.png', 'red'), ('translated.png', 'blue')]:
            Image.new('RGBA', (4, 3), color).save(self.root / name)
        self.original = (self.root/'original.png').read_bytes()
        self.translated = (self.root/'translated.png').read_bytes()
        record = {'id':'UI/Test/Image','family':'howtoplay-images',
                  'source':str(self.root/'original.png'),'sourceSha256':hashlib.sha256(self.original).hexdigest(),
                  'size':[4,3]}
        inventory = json.dumps({'records':[record]}).encode()
        (self.root/'inventory.json').write_bytes(inventory)
        self.document = {'schema':'gtp.full-source-style-preview/v1',
            'sourceInventory':str(self.root/'inventory.json'),
            'sourceInventorySha256':hashlib.sha256(inventory).hexdigest(),
            'records':[{**record,'state':'translate','output':str(self.root/'translated.png'),
                        'sha256':hashlib.sha256(self.translated).hexdigest()}]}

    def load(self):
        path = self.root/'preview.json'
        path.write_text(json.dumps(self.document), encoding='utf-8')
        return reviewed_images.load_preview(path)

    def test_preserves_exact_png_bytes(self):
        self.assertEqual(self.load()['UI/Test/Image']['png'], self.translated)

    def test_preserved_original_has_no_translation_payload(self):
        row = self.document['records'][0]
        row.update(state='unchanged',output=row['source'],sha256=row['sourceSha256'])
        self.assertIsNone(self.load()['UI/Test/Image']['png'])

    def test_changed_pixels_cannot_be_claimed_as_preserved(self):
        self.document['records'][0]['state']='unchanged'
        with self.assertRaisesRegex(ValueError, 'not the original'):self.load()

    def test_digest_mismatch_is_rejected(self):
        (self.root/'translated.png').write_bytes(self.original)
        with self.assertRaisesRegex(ValueError, 'digest/size mismatch'):self.load()

    def test_duplicate_stable_identity_is_rejected(self):
        self.document['records'].append(dict(self.document['records'][0]))
        with self.assertRaisesRegex(ValueError, 'Duplicate or unknown'):self.load()

    def test_omitted_original_is_rejected(self):
        self.document['records']=[]
        with self.assertRaisesRegex(ValueError, 'does not cover'):self.load()

    def test_wrong_dimensions_are_rejected(self):
        Image.new('RGBA',(5,3),'blue').save(self.root/'translated.png')
        self.document['records'][0]['sha256']=hashlib.sha256((self.root/'translated.png').read_bytes()).hexdigest()
        with self.assertRaisesRegex(ValueError, 'dimensions/format'):self.load()

    def test_inventory_mutation_is_rejected(self):
        (self.root/'inventory.json').write_text('{}')
        with self.assertRaisesRegex(ValueError, 'inventory digest'):self.load()

    def test_relative_inputs_are_resolved_against_their_manifests(self):
        self.document['sourceInventory'] = 'inventory.json'
        self.document['records'][0].update(source='original.png', output='translated.png')
        inventory_path = self.root / 'inventory.json'
        inventory = json.loads(inventory_path.read_text())
        inventory['records'][0]['source'] = 'original.png'
        inventory_path.write_text(json.dumps(inventory), encoding='utf-8')
        self.document['sourceInventorySha256'] = hashlib.sha256(inventory_path.read_bytes()).hexdigest()
        self.assertEqual(self.load()['UI/Test/Image']['png'], self.translated)


if __name__ == '__main__':unittest.main()
